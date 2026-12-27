package com.together.buytogether.enroll.service;

import static com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly;
import static com.together.buytogether.common.lock.LockNumberConstants.*;
import static com.together.buytogether.enroll.domain.JoinEnrollDTOFixture.*;
import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import com.together.buytogether.product.domain.Product;
import com.together.buytogether.product.domain.ProductRepository;
import com.together.buytogether.product.domain.ProductStatus;

@SpringBootTest
class EnrollConditionalUpdateTest {

	@Autowired
	EnrollService enrollService;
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

	// 출발한 요청이 조회를 마치고 상품 UPDATE에 닿을 때까지 주는 시간. 락 대기 상한(LOCK_WAIT_SECONDS)보다 짧아야 한다
	private static final long WAIT_UNTIL_BLOCKED_MILLIS = 500;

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
	@DisplayName("상품 행 락을 대기 상한보다 오래 기다린 참여는 락 획득 실패로 롤백되고, 같은 상품의 다음 참여는 정상 처리된다")
	void joinWaitingLongerThanLockWaitFailsAsLockFailureAndRollsBack() throws Exception {
		Member seller = saveMember("seller");
		Member waitingBuyer = saveMember("waiting");
		Member nextBuyer = saveMember("next");
		Long productId = saveProduct(seller, 0L);
		JoinEnrollDTO request = aJoinEnrollDTOFixture().productId(productId).quantity(1L).build();

		long startedAt;
		Throwable thrown;
		try (ProductRowHolder ignored = holdProductRowLock(productId)) {
			startedAt = System.currentTimeMillis();
			thrown = catchThrowable(() -> enrollService.joinBuying(waitingBuyer.getMemberId(), request));
		}
		long elapsedMillis = System.currentTimeMillis() - startedAt;

		// 사전 조회는 락 없이 읽으므로 기다리지 않고, 조건부 UPDATE만 상품 행 락을 기다리다 락 대기 상한에서 끝난다
		assertThat(thrown).isInstanceOf(PessimisticLockingFailureException.class);
		assertThat(elapsedMillis).isBetween(LOCK_WAIT_SECONDS * 1000L, LOCKED_TX_TIMEOUT_SECONDS * 1000L);
		assertThat(enrollRepository.findByMemberIdAndProductId(waitingBuyer.getMemberId(), productId)).isEmpty();

		enrollService.joinBuying(nextBuyer.getMemberId(), request);

		assertThat(productRepository.getByProductId(productId).getSoldQuantity()).isEqualTo(1L);
	}

	@Test
	@DisplayName("사전 검사를 통과한 참여도, 기다리는 동안 다른 트랜잭션이 재고를 가져가 모자라게 되면 재고 초과로 거절된다")
	void joinLosingRaceForStockIsRejectedByUpdateCondition() throws Exception {
		Member seller = saveMember("seller");
		Member buyer = saveMember("buyer");
		Long productId = saveProduct(seller, 0L);
		JoinEnrollDTO request = aJoinEnrollDTOFixture().productId(productId).quantity(2L).build();

		// 참여는 커밋 전의 재고(0개 판매)를 읽어 사전 검사를 통과하고, 조건부 UPDATE에서 기다린다
		List<String> outcomes = outcomesWhileRowHeld(holdAllButOneStock(productId),
			() -> enrollService.joinBuying(buyer.getMemberId(), request));

		// UPDATE는 기다린 뒤 커밋된 최신 행으로 조건을 다시 보므로, 읽은 값이 낡았어도 초과 판매하지 않는다.
		// 상태는 판매 중 그대로라, 상태 조건이 아니라 재고 조건이 막았다
		assertThat(outcomes).containsExactly(ErrorCode.PRODUCT_QUANTITY_EXCEEDED.name());
		Product product = productRepository.getByProductId(productId);
		assertThat(product.getSoldQuantity()).isEqualTo(product.getMaxQuantity() - 1);
		assertThat(product.getStatus()).isEqualTo(ProductStatus.OPEN);
		assertThat(enrollRepository.findByMemberIdAndProductId(buyer.getMemberId(), productId)).isEmpty();
	}

	@Test
	@DisplayName("같은 회원이 동시에 두 번 참여하면 한 번만 반영되고, 나머지는 이미 참여함으로 응답한다")
	void concurrentDoubleJoinAppliesOnce() throws Exception {
		Member seller = saveMember("seller");
		Member buyer = saveMember("buyer");
		Long productId = saveProduct(seller, 0L);
		JoinEnrollDTO request = aJoinEnrollDTOFixture().productId(productId).quantity(1L).build();
		Callable<?> join = () -> enrollService.joinBuying(buyer.getMemberId(), request);

		// 두 참여 모두 중복 사전 조회를 통과한 뒤 상품 UPDATE에서 기다린다
		List<String> outcomes = outcomesWhileRowHeld(holdProductRowLock(productId), join, join);

		// 늦은 참여도 판매 수량은 늘리지만, 참여 INSERT가 유니크 제약에 걸려 예외로 롤백되어 증가도 되돌려진다
		assertThat(outcomes).containsExactlyInAnyOrder("성공", ErrorCode.ENROLL_ALREADY_DONE.name());
		assertThat(productRepository.getByProductId(productId).getSoldQuantity()).isEqualTo(1L);
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM enroll WHERE product_id = ?", Long.class,
			productId)).isEqualTo(1L);
	}

	@Test
	@DisplayName("같은 참여를 동시에 두 번 취소하면 한 번만 반영되고, 나머지는 참여 정보 없음으로 응답한다")
	void concurrentDoubleCancelAppliesOnce() throws Exception {
		Member seller = saveMember("seller");
		Member buyer = saveMember("buyer");
		Long productId = saveProduct(seller, 1L);
		Long enrollId = enrollRepository.save(
			new Enroll(buyer, productRepository.getByProductId(productId), 1L)).getEnrollId();
		Callable<?> cancel = () -> enrollService.cancelBuying(buyer.getMemberId(), enrollId);

		// 두 취소 모두 같은 참여를 읽은 뒤 상품 UPDATE에서 기다린다
		List<String> outcomes = outcomesWhileRowHeld(holdProductRowLock(productId), cancel, cancel);

		// 늦은 취소도 상품 수량은 줄이지만, 참여 DELETE가 지운 행이 0건이라 예외로 롤백되어 감소도 되돌려진다
		assertThat(outcomes).containsExactlyInAnyOrder("성공", ErrorCode.ENROLL_NOT_FOUND.name());
		assertThat(productRepository.getByProductId(productId).getSoldQuantity()).isZero();
	}

	// 요청들이 출발한 뒤 잠시 기다리고, 홀더가 행을 놓기 전에 끝난 요청이 없는지 확인한 다음 놓는다.
	// 조회는 행 락을 기다리지 않으므로 출발 후 WAIT_UNTIL_BLOCKED_MILLIS가 지나면 끝났다고 가정한다. 그러면 끝나지 않은 요청은 상품 UPDATE에서 기다리는 중이다.
	// 이 확인이 없으면 늦게 출발한 요청이 커밋된 값을 읽고 사전 검사에서 같은 에러로 끝나도 테스트가 통과한다
	private List<String> outcomesWhileRowHeld(ProductRowHolder holder, Callable<?>... requests) throws Exception {
		ExecutorService executorService = Executors.newFixedThreadPool(requests.length);
		CountDownLatch started = new CountDownLatch(requests.length);
		List<Future<String>> futures = new ArrayList<>();
		try (holder) {
			for (Callable<?> request : requests) {
				futures.add(executorService.submit(() -> {
					started.countDown();
					return outcomeOf(request);
				}));
			}
			assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
			Thread.sleep(WAIT_UNTIL_BLOCKED_MILLIS);
			assertThat(futures).noneMatch(Future::isDone);
		}
		List<String> outcomes = new ArrayList<>();
		for (Future<String> future : futures) {
			outcomes.add(future.get(10, TimeUnit.SECONDS));
		}
		executorService.shutdown();
		return outcomes;
	}

	private String outcomeOf(Callable<?> request) throws Exception {
		try {
			request.call();
			return "성공";
		} catch (CustomException e) {
			return e.getErrorCode().name();
		}
	}

	private Member saveMember(String role) {
		Member member = memberRepository.save(aMember()
			.email("conditional-" + role + "-" + UUID.randomUUID() + "@test.com")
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

	private ProductRowHolder holdProductRowLock(Long productId) throws InterruptedException {
		return new ProductRowHolder(() -> jdbcTemplate.queryForObject(
			"SELECT product_id FROM product WHERE product_id = ? FOR UPDATE", Long.class, productId));
	}

	private ProductRowHolder holdAllButOneStock(Long productId) throws InterruptedException {
		return new ProductRowHolder(() -> jdbcTemplate.update(
			"UPDATE product SET sold_quantity = max_quantity - 1 WHERE product_id = ?", productId));
	}

	// 다른 트랜잭션이 상품 행을 잠그거나 고친 채 커밋하지 않은 상황을 만든다. close()하면 커밋해 락을 놓는다.
	private final class ProductRowHolder implements AutoCloseable {
		private final CountDownLatch release = new CountDownLatch(1);
		private final Thread thread;

		private ProductRowHolder(Runnable statement) throws InterruptedException {
			CountDownLatch held = new CountDownLatch(1);
			thread = new Thread(() -> transactionTemplate.executeWithoutResult(status -> {
				statement.run();
				held.countDown();
				awaitUninterruptibly(release, 10, TimeUnit.SECONDS);
			}));
			thread.start();
			if (!held.await(5, TimeUnit.SECONDS)) {
				throw new AssertionError("상품 행을 잡지 못했다");
			}
		}

		@Override
		public void close() throws InterruptedException {
			release.countDown();
			thread.join();
		}
	}
}
