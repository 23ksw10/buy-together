package com.together.buytogether.product.repository;

import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static org.assertj.core.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;

import com.together.buytogether.config.JpaAuditingConfig;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.member.domain.MemberRepository;
import com.together.buytogether.product.domain.Product;
import com.together.buytogether.product.domain.ProductRepository;
import com.together.buytogether.product.domain.ProductStatus;

@DisplayName("Product JPA 연결 테스트")
@DataJpaTest
@Import(JpaAuditingConfig.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
public class ProductRepositoryTest {
	@Autowired
	private ProductRepository productRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private TestEntityManager entityManager;
	private Product product;
	private Member savedMember;

	@BeforeEach
	void setUp() {
		Member member = aMember().build();
		savedMember = memberRepository.save(member);
		product = aProduct().member(savedMember).build();
	}

	@Test
	@DisplayName("insert 테스트")
	void insertProduct() {
		productRepository.save(product);
		assertThat(productRepository.count()).isEqualTo(1);
	}

	@Test
	@DisplayName("select 테스트")
	void selectProduct() {
		productRepository.save(product);
		List<Product> products = productRepository.findAll();
		assertThat(products).isNotNull().hasSize(1);
	}

	@Test
	@DisplayName("update 테스트")
	void updateProduct() {
		Product savedProduct = productRepository.save(product);
		savedProduct.update(
			"newTitle",
			product.getContent(),
			product.getStatus(),
			product.getExpiredAt(),
			product.getPrice(),
			product.getMaxQuantity());
		Product updatedProduct = productRepository.saveAndFlush(savedProduct);

		assertThat(updatedProduct).hasFieldOrPropertyWithValue("title", "newTitle");
	}

	@Test
	@DisplayName("delete 테스트")
	void deleteProduct() {
		productRepository.save(product);
		assertThat(productRepository.count()).isEqualTo(1);

		productRepository.delete(product);
		assertThat(productRepository.count()).isEqualTo(0);
	}

	@Test
	@DisplayName("재고가 남으면 판매 수량만 늘리고 판매 중 상태를 유지한다")
	void increaseSoldQuantityKeepsOpenWhileStockRemains() {
		Long productId = saveProduct(ProductStatus.OPEN, 98L, 100L);

		int updated = productRepository.increaseSoldQuantityIfJoinable(productId, 1L);

		assertThat(updated).isEqualTo(1);
		assertSoldQuantityAndStatus(productId, 99L, ProductStatus.OPEN);
	}

	// SET 순서가 바뀌어 상태가 늘어난 수량으로 계산되면, 이 테스트는 OPEN, 바로 위 테스트는 SOLD_OUT이 된다
	@Test
	@DisplayName("마지막 재고가 팔리면 품절 상태가 된다")
	void increaseSoldQuantityMarksSoldOutOnLastStock() {
		Long productId = saveProduct(ProductStatus.OPEN, 99L, 100L);

		int updated = productRepository.increaseSoldQuantityIfJoinable(productId, 1L);

		assertThat(updated).isEqualTo(1);
		assertSoldQuantityAndStatus(productId, 100L, ProductStatus.SOLD_OUT);
	}

	@Test
	@DisplayName("남은 재고보다 많이 사려 하면 아무 행도 바꾸지 않는다")
	void increaseSoldQuantityRejectsQuantityOverStock() {
		Long productId = saveProduct(ProductStatus.OPEN, 99L, 100L);

		int updated = productRepository.increaseSoldQuantityIfJoinable(productId, 2L);

		assertThat(updated).isZero();
		assertSoldQuantityAndStatus(productId, 99L, ProductStatus.OPEN);
	}

	@Test
	@DisplayName("마감된 상품은 재고가 남아도 아무 행도 바꾸지 않는다")
	void increaseSoldQuantityRejectsClosedProduct() {
		Long productId = saveProduct(ProductStatus.CLOSED, 0L, 100L);

		int updated = productRepository.increaseSoldQuantityIfJoinable(productId, 1L);

		assertThat(updated).isZero();
		assertSoldQuantityAndStatus(productId, 0L, ProductStatus.CLOSED);
	}

	@Test
	@DisplayName("수량이 0 이하면 아무 행도 바꾸지 않는다")
	void increaseSoldQuantityRejectsNonPositiveQuantity() {
		Long productId = saveProduct(ProductStatus.OPEN, 5L, 100L);

		int updated = productRepository.increaseSoldQuantityIfJoinable(productId, 0L);

		assertThat(updated).isZero();
		assertSoldQuantityAndStatus(productId, 5L, ProductStatus.OPEN);
	}

	@Test
	@DisplayName("판매 수량을 줄이면 품절 상품은 다시 판매 중이 된다")
	void decreaseSoldQuantityReopensSoldOutProduct() {
		Long productId = saveProduct(ProductStatus.SOLD_OUT, 100L, 100L);

		productRepository.decreaseSoldQuantity(productId, 1L);

		assertSoldQuantityAndStatus(productId, 99L, ProductStatus.OPEN);
	}

	@Test
	@DisplayName("마감된 상품은 판매 수량을 줄여도 마감 상태를 유지한다")
	void decreaseSoldQuantityKeepsClosedProductClosed() {
		Long productId = saveProduct(ProductStatus.CLOSED, 5L, 100L);

		productRepository.decreaseSoldQuantity(productId, 1L);

		assertSoldQuantityAndStatus(productId, 4L, ProductStatus.CLOSED);
	}

	private Long saveProduct(ProductStatus status, Long soldQuantity, Long maxQuantity) {
		return productRepository.save(aProduct().member(savedMember)
			.status(status)
			.soldQuantity(soldQuantity)
			.maxQuantity(maxQuantity)
			.build()).getProductId();
	}

	// 네이티브 UPDATE는 영속성 컨텍스트를 거치지 않으므로, 비우고 DB에서 다시 읽는다
	private void assertSoldQuantityAndStatus(Long productId, Long soldQuantity, ProductStatus status) {
		entityManager.clear();
		Product product = productRepository.getByProductId(productId);
		assertThat(product.getSoldQuantity()).isEqualTo(soldQuantity);
		assertThat(product.getStatus()).isEqualTo(status);
	}
}
