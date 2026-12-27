package com.together.buytogether.product.domain;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.together.buytogether.common.error.CustomException;

public class ProductDomainTest {
	@Test
	@DisplayName("상품 수정")
	void updateProduct() {
		Product product = ProductFixture.aProduct().build();
		String beforeTitle = product.getTitle();
		String beforeContent = product.getContent();
		product.update("newTitle", "newContent", ProductStatus.OPEN, LocalDateTime.now().plusDays(2), 2000L, 200L);
		assertThat(beforeTitle).isEqualTo("title");
		assertThat(product.getTitle()).isEqualTo("newTitle");
		assertThat(beforeContent).isEqualTo("content");
		assertThat(product.getContent()).isEqualTo("newContent");
		assertThat(product.getPrice()).isEqualTo(2000L);
		assertThat(product.getMaxQuantity()).isEqualTo(200L);
	}

	@Test
	@DisplayName("상품 수정 - 상품 상태가 CLOSED 경우 예외가 발생한다")
	void throwExceptionWhenUpdateClosedProduct() {
		Product product = ProductFixture.aProduct().status(ProductStatus.CLOSED).build();
		assertThatThrownBy(() -> {
			product.update("newTitle",
				"newContent",
				ProductStatus.OPEN,
				LocalDateTime.now().plusDays(2),
				2000L,
				200L);
		})
			.isInstanceOf(CustomException.class)
			.hasMessage("이미 마감된 상품입니다");

	}

	// 판매자가 확인한 뒤 구매가 먼저 커밋되면 올바른 수정 요청도 이 상태를 만난다
	@Test
	@DisplayName("상품 수정 - 최대 수량을 이미 팔린 수량보다 낮추면 예외가 발생하고 상품은 그대로다")
	void throwExceptionWhenMaxQuantityIsLowerThanSoldQuantity() {
		Product product = ProductFixture.aProduct()
			.soldQuantity(51L)
			.maxQuantity(100L)
			.build();

		assertThatThrownBy(() -> product.update("newTitle",
			"newContent",
			ProductStatus.OPEN,
			LocalDateTime.now().plusDays(2),
			2000L,
			50L))
			.isInstanceOf(CustomException.class)
			.hasMessage("최대 판매량은 현재 판매량보다 작을 수 없습니다");

		assertThat(product.getTitle()).isEqualTo("title");
		assertThat(product.getMaxQuantity()).isEqualTo(100L);
	}

	@Test
	@DisplayName("판매 수량이 최대 수량에 도달하면 SOLD_OUT 상태가 된다")
	void markSoldOutWhenSoldQuantityReachesMaxQuantity() {
		Product product = ProductFixture.aProduct()
			.soldQuantity(9L)
			.maxQuantity(10L)
			.build();

		product.increaseSoldQuantity(1L);

		assertThat(product.getSoldQuantity()).isEqualTo(10L);
		assertThat(product.getStatus()).isEqualTo(ProductStatus.SOLD_OUT);
	}

	@Test
	@DisplayName("남은 재고보다 많이 구매할 수 없다")
	void throwExceptionWhenJoinQuantityExceedsStock() {
		Product product = ProductFixture.aProduct()
			.soldQuantity(9L)
			.maxQuantity(10L)
			.build();

		assertThatThrownBy(() -> product.validateJoinable(2L))
			.isInstanceOf(CustomException.class)
			.hasMessage("구매 한도가 초과 되었습니다");
	}

	@Test
	@DisplayName("구매 수량은 1 이상이어야 한다")
	void throwExceptionWhenJoinQuantityIsNotPositive() {
		Product product = ProductFixture.aProduct().build();

		assertThatThrownBy(() -> product.validateJoinable(0L))
			.isInstanceOf(CustomException.class)
			.hasMessage("구매량은 음수가 될 수 없습니다");
	}

	@Test
	@DisplayName("SOLD_OUT 상품은 추가 구매에 참여할 수 없다")
	void throwExceptionWhenJoinSoldOutProduct() {
		Product product = ProductFixture.aProduct()
			.status(ProductStatus.SOLD_OUT)
			.soldQuantity(10L)
			.maxQuantity(10L)
			.build();

		assertThatThrownBy(() -> product.validateJoinable(1L))
			.isInstanceOf(CustomException.class)
			.hasMessage("상품 재고가 모두 소진되었습니다");
	}

	@Test
	@DisplayName("SOLD_OUT 상품의 구매가 취소되면 OPEN 상태가 된다")
	void reopenSoldOutProductWhenSoldQuantityDecreases() {
		Product product = ProductFixture.aProduct()
			.status(ProductStatus.SOLD_OUT)
			.soldQuantity(10L)
			.maxQuantity(10L)
			.build();

		product.decreaseSoldQuantity(1L);

		assertThat(product.getSoldQuantity()).isEqualTo(9L);
		assertThat(product.getStatus()).isEqualTo(ProductStatus.OPEN);
	}
}
