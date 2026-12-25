package com.together.buytogether.enroll.service;

import static com.together.buytogether.enroll.domain.JoinEnrollDTOFixture.*;
import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doAnswer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.common.service.CommonProductService;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.member.domain.MemberRepository;
import com.together.buytogether.product.domain.ProductRepository;

@SpringBootTest
class EnrollLostLockTest {

	@SpyBean
	CommonProductService commonProductService;
	@Autowired
	EnrollFacade enrollFacade;
	@Autowired
	RedissonClient redissonClient;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	ProductRepository productRepository;
	@Autowired
	JdbcTemplate jdbcTemplate;

	private final List<Long> memberIds = new ArrayList<>();
	private Long productId;

	@AfterEach
	void cleanup() {
		jdbcTemplate.update("DELETE FROM enroll WHERE product_id = ?", productId);
		productRepository.deleteAllByIdInBatch(List.of(productId));
		memberRepository.deleteAllByIdInBatch(memberIds);
	}

	@Test
	@DisplayName("커밋 전에 락이 사라져 다른 참여가 먼저 끝나면, 늦은 참여는 롤백되고 락 획득 실패(503)로 응답한다")
	void lateJoinFailsWhenLockIsLostBeforeCommit() {
		Member seller = saveMember("seller");
		Member lateBuyer = saveMember("late-buyer");
		Member fastBuyer = saveMember("fast-buyer");
		productId = productRepository.save(aProduct().member(seller).build()).getProductId();

		// 늦은 참여가 상품을 읽은 직후 락이 사라지고, 그사이 다른 참여가 끝까지 처리된다
		doAnswer(invocation -> {
			Object readBeforeLockLoss = invocation.callRealMethod();
			redissonClient.getLock("enroll_lock_" + productId).forceUnlock();
			CompletableFuture.runAsync(() -> join(fastBuyer)).join();
			return readBeforeLockLoss;
		}).doCallRealMethod().when(commonProductService).getProduct(productId);

		Throwable lateJoinFailure = catchThrowable(() -> join(lateBuyer));

		assertThat(enrolledBuyerIds()).containsExactly(fastBuyer.getMemberId());
		assertThat(productRepository.getByProductId(productId).getSoldQuantity()).isEqualTo(1L);
		assertThat(lateJoinFailure).isInstanceOfSatisfying(CustomException.class, e ->
			assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOCK_ACQUISITION_FAILED));
	}

	private void join(Member buyer) {
		enrollFacade.joinBuying(buyer.getMemberId(), aJoinEnrollDTOFixture().productId(productId).quantity(1L).build());
	}

	private List<Long> enrolledBuyerIds() {
		return jdbcTemplate.queryForList("SELECT member_id FROM enroll WHERE product_id = ?", Long.class, productId);
	}

	private Member saveMember(String role) {
		Member member = memberRepository.save(aMember()
			.email("lost-lock-" + role + "-" + UUID.randomUUID() + "@test.com")
			.build());
		memberIds.add(member.getMemberId());
		return member;
	}
}
