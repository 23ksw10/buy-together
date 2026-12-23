package com.together.buytogether.product.service;

import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static com.together.buytogether.product.domain.UpdateProductDTOFixture.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.together.buytogether.member.domain.Member;
import com.together.buytogether.member.domain.MemberRepository;
import com.together.buytogether.product.domain.Product;
import com.together.buytogether.product.domain.ProductRepository;

@SpringBootTest
class ProductFacadeTest {

	@Autowired
	ProductFacade productFacade;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	ProductRepository productRepository;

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
		productRepository.deleteAllByIdInBatch(List.of(productId));
		memberRepository.deleteAllByIdInBatch(memberIds);
	}

	@Test
	@DisplayName("판매자가 수정한 상품은 DB에 반영된다")
	void updateProductIsSaved() {
		updatePrice(2000L);

		assertThat(savedProduct().getPrice()).isEqualTo(2000L);
	}

	private void updatePrice(Long price) {
		productFacade.updateProduct(sellerId, productId, aUpdateProductDTO().price(price).build());
	}

	private Product savedProduct() {
		return productRepository.getByProductId(productId);
	}

	private Member saveMember(String role) {
		Member member = memberRepository.save(aMember()
			.email("product-facade-" + role + "-" + UUID.randomUUID() + "@test.com")
			.build());
		memberIds.add(member.getMemberId());
		return member;
	}
}
