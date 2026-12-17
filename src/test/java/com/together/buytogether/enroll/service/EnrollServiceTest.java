package com.together.buytogether.enroll.service;

import static com.together.buytogether.enroll.domain.JoinEnrollDTOFixture.*;
import static com.together.buytogether.member.domain.MemberFixture.*;
import static com.together.buytogether.product.domain.ProductFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.common.service.CommonMemberService;
import com.together.buytogether.enroll.domain.Enroll;
import com.together.buytogether.enroll.domain.EnrollRepository;
import com.together.buytogether.enroll.dto.request.JoinEnrollDTO;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.product.domain.Product;
import com.together.buytogether.product.domain.ProductRepository;

@ExtendWith(MockitoExtension.class)
public class EnrollServiceTest {
	Long productId;
	Long memberId;
	Member member;
	Product product;

	@Mock
	private CommonMemberService commonMemberService;
	@Mock
	private ProductRepository productRepository;
	@Mock
	private EnrollRepository enrollRepository;
	@InjectMocks
	private EnrollService enrollService;

	@BeforeEach
	void setUp() {
		member = aMember().memberId(1L).build();
		member.setId(1L);
		product = aProduct().member(member).build();
		product.setProductId(1L);
		memberId = 1L;
		productId = 1L;
	}

	@Test
	@DisplayName("구매 참여 조건이 충족될 때 구매에 참여할 수 있다")
	void joinBuyingSuccess() {
		Product joinProduct = aProduct().member(member).soldQuantity(1L).build();
		joinProduct.setProductId(productId);
		Enroll existingEnroll = Enroll.builder()
			.member(member)
			.product(joinProduct)
			.build();
		existingEnroll.setId(1L);
		existingEnroll.setCreatedAt(LocalDateTime.now());
		JoinEnrollDTO joinEnrollDTO = aJoinEnrollDTOFixture().build();
		given(commonMemberService.getMember(memberId)).willReturn(member);
		given(productRepository.getByProductIdForUpdate(productId)).willReturn(joinProduct);
		given(enrollRepository.findByMemberIdAndProductId(memberId, productId)).willReturn(Optional.empty());
		given(enrollRepository.save(any(Enroll.class))).willReturn(existingEnroll);

		enrollService.joinBuying(memberId, joinEnrollDTO);

		then(enrollRepository).should().save(any(Enroll.class));
	}

	@Test
	@DisplayName("이미 구매에 참여한 경우 참여할 수 없다")
	void alreadyEnrolledJoinBuyingFail() {
		Enroll existingEnroll = Enroll.builder()
			.member(member)
			.product(product)
			.build();
		given(commonMemberService.getMember(memberId)).willReturn(member);
		given(productRepository.getByProductIdForUpdate(productId)).willReturn(product);
		given(enrollRepository.findByMemberIdAndProductId(memberId, productId)).willReturn(Optional.of(existingEnroll));
		JoinEnrollDTO joinEnrollDTO = aJoinEnrollDTOFixture().build();

		assertThrows(CustomException.class, () -> enrollService.joinBuying(memberId, joinEnrollDTO));

		then(enrollRepository).should(never()).save(any(Enroll.class));
	}

	// 사전 조회와 저장 사이에 같은 회원의 다른 요청이 먼저 저장된 경우를 저장 시점의 제약 위반으로 재현한다
	@Test
	@DisplayName("사전 조회를 통과했더라도 DB 유니크 제약에 걸리면 이미 참여한 것으로 응답한다")
	void duplicateEnrollRejectedByDatabaseJoinBuyingFail() {
		given(commonMemberService.getMember(memberId)).willReturn(member);
		given(productRepository.getByProductIdForUpdate(productId)).willReturn(product);
		given(enrollRepository.findByMemberIdAndProductId(memberId, productId)).willReturn(Optional.empty());
		given(enrollRepository.save(any(Enroll.class))).willThrow(DataIntegrityViolationException.class);
		JoinEnrollDTO joinEnrollDTO = aJoinEnrollDTOFixture().build();

		CustomException exception = assertThrows(CustomException.class,
			() -> enrollService.joinBuying(memberId, joinEnrollDTO));

		assertEquals(ErrorCode.ENROLL_ALREADY_DONE, exception.getErrorCode());
	}

	@Test
	@DisplayName("구매 참여를 취소할 수 있다")
	void cancelBuyingSuccess() {
		Long enrollId = 1L;
		Long buyQuantity = 1L;
		Product enrolledProduct = aProduct().member(member).soldQuantity(1L).build();
		enrolledProduct.setProductId(productId);
		Enroll existingEnroll = Enroll.builder()
			.member(member)
			.product(enrolledProduct)
			.quantity(buyQuantity)
			.build();
		given(productRepository.getByProductIdForUpdate(productId)).willReturn(enrolledProduct);
		given(enrollRepository.getEnroll(enrollId)).willReturn(existingEnroll);

		enrollService.cancelBuying(memberId, enrollId, productId);

		then(enrollRepository).should().delete(existingEnroll);
		assertEquals(0L, enrolledProduct.getSoldQuantity());
	}

	@Test
	@DisplayName("잠근 상품이 참여의 상품과 다르면 다른 상품의 판매 수량을 건드리지 않고 취소를 거부한다")
	void cancelBuyingRejectsLockedProductOtherThanEnrolledOne() {
		Long enrollId = 1L;
		Long otherProductId = 2L;
		product.increaseSoldQuantity(1L);
		Product otherProduct = aProduct().member(member).soldQuantity(1L).build();
		otherProduct.setProductId(otherProductId);
		Enroll existingEnroll = Enroll.builder()
			.member(member)
			.product(product)
			.quantity(1L)
			.build();
		given(productRepository.getByProductIdForUpdate(otherProductId)).willReturn(otherProduct);
		given(enrollRepository.getEnroll(enrollId)).willReturn(existingEnroll);

		assertThrows(IllegalArgumentException.class,
			() -> enrollService.cancelBuying(memberId, enrollId, otherProductId));

		then(enrollRepository).should(never()).delete(any(Enroll.class));
		assertEquals(1L, otherProduct.getSoldQuantity());
	}

	@Test
	@DisplayName("구매 참여한 적이 없을 경우 취소할 수 없다")
	void nonExistingEnrollCancelBuyingFail() {
		Long enrollId = 1L;
		given(enrollRepository.getEnroll(enrollId)).willThrow(CustomException.class);

		assertThrows(CustomException.class, () -> enrollService.cancelBuying(memberId, enrollId, productId));

		then(enrollRepository).should(never()).save(any(Enroll.class));
	}
}
