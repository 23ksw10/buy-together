package com.together.buytogether.enroll.service;

import static com.together.buytogether.common.lock.LockNumberConstants.*;
import static com.together.buytogether.enroll.domain.JoinEnrollDTOFixture.*;
import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.enroll.domain.Enroll;
import com.together.buytogether.enroll.domain.EnrollRepository;
import com.together.buytogether.enroll.dto.request.JoinEnrollDTO;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.member.domain.MemberRepository;
import com.together.buytogether.product.domain.ProductRepository;

@SpringBootTest
class EnrollPessimisticLockTest {

	@Autowired
	EnrollFacade enrollFacade;
	@Autowired
	EnrollRepository enrollRepository;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	ProductRepository productRepository;
	@Autowired
	TransactionTemplate transactionTemplate;
	@Autowired
	JdbcTemplate jdbcTemplate;

	private final List<Long> memberIds = new ArrayList<>();
	private final List<Long> productIds = new ArrayList<>();

	@AfterEach
	void cleanup() {
		productIds.forEach(productId -> jdbcTemplate.update("DELETE FROM enroll WHERE product_id = ?", productId));
		productRepository.deleteAllByIdInBatch(productIds);
		memberRepository.deleteAllByIdInBatch(memberIds);
	}

	@Test
	@DisplayName("커넥션 풀의 세션은 락 대기 상한으로 LOCK_WAIT_SECONDS를 쓴다")
	void poolSessionsWaitForRowLocksUpToLockWaitSeconds() {
		Integer lockWaitTimeout = jdbcTemplate.queryForObject("SELECT @@SESSION.innodb_lock_wait_timeout",
			Integer.class);

		assertThat(lockWaitTimeout).isEqualTo(LOCK_WAIT_SECONDS);
	}

	@Test
	@DisplayName("상품 락을 대기 상한보다 오래 기다린 참여는 락 획득 실패로 롤백되고, 같은 상품의 다음 참여는 정상 처리된다")
	void joinWaitingLongerThanLockWaitFailsAsLockFailureAndRollsBack() throws Exception {
		Member seller = saveMember("seller");
		Member waitingBuyer = saveMember("waiting");
		Member nextBuyer = saveMember("next");
		Long productId = saveProduct(seller, 0L);
		JoinEnrollDTO request = aJoinEnrollDTOFixture().productId(productId).quantity(1L).build();

		long startedAt;
		Throwable thrown;
		try (ProductLockHolder ignored = ProductLockHolder.hold(transactionTemplate, jdbcTemplate, productId)) {
			startedAt = System.currentTimeMillis();
			thrown = catchThrowable(() -> enrollFacade.joinBuying(waitingBuyer.getMemberId(), request));
		}
		long elapsedMillis = System.currentTimeMillis() - startedAt;

		// JDBC 쿼리 타임아웃으로 대기를 끊으면 HikariCP가 커넥션을 폐기해 롤백 실패 예외(TransactionSystemException)가
		// 원래 원인을 가린다. 락 실패 예외가 그대로 보인다는 것은 롤백이 살아 있는 커넥션에서 정상 수행됐다는 뜻이다.
		assertThat(thrown).isInstanceOf(PessimisticLockingFailureException.class);
		assertThat(elapsedMillis).isBetween(LOCK_WAIT_SECONDS * 1000L, LOCKED_TX_TIMEOUT_SECONDS * 1000L);
		assertThat(enrollRepository.findByMemberIdAndProductId(waitingBuyer.getMemberId(), productId)).isEmpty();

		enrollFacade.joinBuying(nextBuyer.getMemberId(), request);

		assertThat(productRepository.getByProductId(productId).getSoldQuantity()).isEqualTo(1L);
	}

	@Test
	@DisplayName("같은 참여를 동시에 두 번 취소하면 한 번만 반영되고, 나머지는 참여 정보 없음으로 응답한다")
	void concurrentDoubleCancelAppliesOnce() throws Exception {
		Member seller = saveMember("seller");
		Member buyer = saveMember("buyer");
		Long productId = saveProduct(seller, 1L);
		Long enrollId = enrollRepository.save(
			new Enroll(buyer, productRepository.getByProductId(productId), 1L)).getEnrollId();
		ExecutorService executorService = Executors.newFixedThreadPool(2);

		List<Future<String>> futures = new ArrayList<>();
		try (ProductLockHolder ignored = ProductLockHolder.hold(transactionTemplate, jdbcTemplate, productId)) {
			for (int i = 0; i < 2; i++) {
				futures.add(executorService.submit(() -> cancelOutcome(buyer.getMemberId(), enrollId)));
			}
			// 상품 락을 쥔 동안 두 취소가 락 앞까지 와서 기다리게 한다. 락 대기 상한(3초)보다 짧아야 한다
			Thread.sleep(500);
		}
		List<String> outcomes = new ArrayList<>();
		for (Future<String> future : futures) {
			outcomes.add(future.get(10, TimeUnit.SECONDS));
		}
		executorService.shutdown();

		// 락을 참여 조회보다 늦게 잡으면, 두 번째 취소는 이미 지워진 참여를 지우려다
		// CustomException이 아닌 예외로 끝나 future.get()이 실패한다
		assertThat(outcomes).containsExactlyInAnyOrder("성공", ErrorCode.ENROLL_NOT_FOUND.name());
		assertThat(productRepository.getByProductId(productId).getSoldQuantity()).isZero();
	}

	private String cancelOutcome(Long memberId, Long enrollId) {
		try {
			enrollFacade.cancelBuying(memberId, enrollId);
			return "성공";
		} catch (CustomException e) {
			return e.getErrorCode().name();
		}
	}

	private Member saveMember(String role) {
		Member member = memberRepository.save(aMember()
			.email("pessimistic-" + role + "-" + UUID.randomUUID() + "@test.com")
			.build());
		memberIds.add(member.getMemberId());
		return member;
	}

	private Long saveProduct(Member seller, Long soldQuantity) {
		Long productId = productRepository.save(aProduct().member(seller).soldQuantity(soldQuantity).build())
			.getProductId();
		productIds.add(productId);
		return productId;
	}

	// 다른 트랜잭션이 상품 행을 FOR UPDATE로 잡고 있는 상황을 만든다. close()하면 커밋해 락을 놓는다.
	private static final class ProductLockHolder implements AutoCloseable {
		private final CountDownLatch release = new CountDownLatch(1);
		private final Thread thread;

		private ProductLockHolder(TransactionTemplate transactionTemplate, JdbcTemplate jdbcTemplate, Long productId,
			CountDownLatch locked) {
			this.thread = new Thread(() -> transactionTemplate.executeWithoutResult(status -> {
				jdbcTemplate.queryForObject("SELECT product_id FROM product WHERE product_id = ? FOR UPDATE",
					Long.class, productId);
				locked.countDown();
				awaitRelease();
			}));
		}

		static ProductLockHolder hold(TransactionTemplate transactionTemplate, JdbcTemplate jdbcTemplate,
			Long productId) throws InterruptedException {
			CountDownLatch locked = new CountDownLatch(1);
			ProductLockHolder holder = new ProductLockHolder(transactionTemplate, jdbcTemplate, productId, locked);
			holder.thread.start();
			if (!locked.await(5, TimeUnit.SECONDS)) {
				throw new AssertionError("상품 락을 잡지 못했다");
			}
			return holder;
		}

		private void awaitRelease() {
			try {
				release.await(LOCKED_TX_TIMEOUT_SECONDS * 2L, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		@Override
		public void close() throws InterruptedException {
			release.countDown();
			thread.join();
		}
	}
}
