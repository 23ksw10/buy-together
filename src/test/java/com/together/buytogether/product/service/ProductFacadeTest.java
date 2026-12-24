package com.together.buytogether.product.service;

import static com.together.buytogether.common.lock.LockNumberConstants.LOCKED_TX_TIMEOUT_SECONDS;
import static com.together.buytogether.enroll.domain.JoinEnrollDTOFixture.*;
import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static com.together.buytogether.product.domain.UpdateProductDTOFixture.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.enroll.service.EnrollFacade;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.member.domain.MemberRepository;
import com.together.buytogether.product.domain.Product;
import com.together.buytogether.product.domain.ProductRepository;
import com.together.buytogether.product.domain.ProductStatus;

@SpringBootTest
class ProductFacadeTest {

	private static final int BUYER_COUNT = 30;
	private static final int UPDATE_COUNT = 20;

	@Autowired
	ProductFacade productFacade;
	@Autowired
	EnrollFacade enrollFacade;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	ProductRepository productRepository;
	@Autowired
	JdbcTemplate jdbcTemplate;
	@Autowired
	TransactionTemplate transactionTemplate;

	private final List<Long> memberIds = new ArrayList<>();
	private Long sellerId;
	private Long productId;

	@BeforeEach
	void setUp() {
		Member seller = saveMember("seller");
		sellerId = seller.getMemberId();
		productId = productRepository.save(aProduct().member(seller).price(1000L).build()).getProductId();
	}

	@AfterEach
	void cleanup() {
		jdbcTemplate.update("DELETE FROM enroll WHERE product_id = ?", productId);
		productRepository.deleteAllByIdInBatch(List.of(productId));
		memberRepository.deleteAllByIdInBatch(memberIds);
	}

	@Test
	@DisplayName("판매자가 수정한 상품은 DB에 반영된다")
	void updateProductIsSaved() {
		updatePrice(2000L);

		assertThat(savedProduct().getPrice()).isEqualTo(2000L);
	}

	@Test
	@DisplayName("참여가 몰리는 중에 상품을 수정해도 판매 수량과 수정한 가격이 모두 남는다")
	void updateDuringJoinsKeepsBothSides() {
		whileBuyersJoin(() -> {
			for (int i = 1; i <= UPDATE_COUNT; i++) {
				updatePrice(1000L + i);
			}
		});

		assertThat(savedProduct().getSoldQuantity()).isEqualTo(enrolledQuantity());
		assertThat(savedProduct().getPrice()).isEqualTo(1000L + UPDATE_COUNT);
	}

	@Test
	@DisplayName("참여가 몰리는 중에 삭제한 상품은 다시 판매 중이 되지 않는다")
	void deleteDuringJoinsKeepsProductClosed() {
		whileBuyersJoin(() -> productFacade.deleteProduct(sellerId, productId));

		assertThat(savedProduct().getStatus()).isEqualTo(ProductStatus.CLOSED);
		assertThat(savedProduct().getSoldQuantity()).isEqualTo(enrolledQuantity());
	}

	@Test
	@DisplayName("다른 트랜잭션이 상품 행을 놓지 않으면 수정은 트랜잭션 시간 상한에서 실패한다")
	void updateGivesUpWhenProductRowStaysLocked() {
		transactionTemplate.executeWithoutResult(status -> {
			jdbcTemplate.queryForList("SELECT product_id FROM product WHERE product_id = ? FOR UPDATE", productId);

			assertThat(CompletableFuture.runAsync(() -> updatePrice(2000L)))
				.failsWithin(Duration.ofSeconds(LOCKED_TX_TIMEOUT_SECONDS + 1))
				.withThrowableOfType(ExecutionException.class)
				// 낙관적 락은 커밋 때 보내는 UPDATE에서 행을 기다린다. 버전 충돌이 아니므로 재시도하지 않는다
				.withCauseInstanceOf(QueryTimeoutException.class);
		});

		assertThat(savedProduct().getPrice()).isEqualTo(1000L);
	}

	// 구매자를 먼저 모두 저장한 뒤 한꺼번에 참여시킨다. 첫 참여가 끝나면 판매자가 움직여 나머지 참여와 겹친다
	private void whileBuyersJoin(Runnable sellerAction) {
		List<Long> buyerIds = new ArrayList<>();
		for (int i = 0; i < BUYER_COUNT; i++) {
			buyerIds.add(saveMember("buyer").getMemberId());
		}

		ExecutorService buyers = Executors.newFixedThreadPool(BUYER_COUNT);
		CompletableFuture<?>[] joins = buyerIds.stream()
			.map(buyerId -> CompletableFuture.runAsync(() -> join(buyerId), buyers))
			.toArray(CompletableFuture[]::new);

		CompletableFuture.anyOf(joins).join();
		sellerAction.run();
		CompletableFuture.allOf(joins).join();
		buyers.shutdown();
	}

	private void join(Long buyerId) {
		try {
			enrollFacade.joinBuying(buyerId, aJoinEnrollDTOFixture().productId(productId).quantity(1L).build());
		} catch (CustomException ignored) {
			// 삭제된 상품이거나 제한 시간 안에 재시도가 성공하지 못해 거절된 참여는 무시한다. 그 밖의 예외는 allOf().join()에서 실패로 드러난다
		}
	}

	private void updatePrice(Long price) {
		productFacade.updateProduct(sellerId, productId, aUpdateProductDTO().price(price).build());
	}

	private Product savedProduct() {
		return productRepository.getByProductId(productId);
	}

	private Long enrolledQuantity() {
		return jdbcTemplate.queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM enroll WHERE product_id = ?",
			Long.class, productId);
	}

	private Member saveMember(String role) {
		Member member = memberRepository.save(aMember()
			.email("product-facade-" + role + "-" + UUID.randomUUID() + "@test.com")
			.build());
		memberIds.add(member.getMemberId());
		return member;
	}
}
