package com.together.buytogether.enroll.service;

import static com.google.common.util.concurrent.Uninterruptibles.sleepUninterruptibly;
import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.enroll.domain.Enroll;
import com.together.buytogether.enroll.domain.EnrollRepository;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.member.domain.MemberRepository;
import com.together.buytogether.product.domain.ProductRepository;

@SpringBootTest
class EnrollOptimisticLockTest {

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
	@DisplayName("같은 참여를 동시에 두 번 취소하면 한 번만 반영되고, 나머지는 재시도에서 참여 정보 없음으로 응답한다")
	void concurrentDoubleCancelAppliesOnce() {
		Member seller = saveMember("seller");
		Member buyer = saveMember("buyer");
		Long productId = saveProduct(seller, 1L);
		Long enrollId = enrollRepository.save(
			new Enroll(buyer, productRepository.getByProductId(productId), 1L)).getEnrollId();

		List<CompletableFuture<String>> cancels = new ArrayList<>();
		transactionTemplate.executeWithoutResult(status -> {
			jdbcTemplate.queryForList("SELECT product_id FROM product WHERE product_id = ? FOR UPDATE", productId);
			for (int i = 0; i < 2; i++) {
				cancels.add(CompletableFuture.supplyAsync(() -> cancelOutcome(buyer.getMemberId(), enrollId)));
			}
			// 두 취소가 같은 참여와 같은 version을 읽은 뒤, 커밋 때 보내는 상품 UPDATE에서 기다리게 한다.
			// 트랜잭션 timeout(3초)보다 짧아야 한다
			sleepUninterruptibly(500, TimeUnit.MILLISECONDS);
		});
		List<String> outcomes = cancels.stream().map(CompletableFuture::join).toList();

		// 늦은 취소는 version 조건에 걸려 0건을 갱신하고 재시도된다.
		// 재시도는 새 트랜잭션에서 참여를 다시 조회하므로, 이미 지워진 참여는 참여 정보 없음으로 끝난다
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
			.email("optimistic-" + role + "-" + UUID.randomUUID() + "@test.com")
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
}
