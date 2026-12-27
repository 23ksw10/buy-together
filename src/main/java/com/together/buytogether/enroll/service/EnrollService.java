package com.together.buytogether.enroll.service;

import static com.together.buytogether.common.lock.LockNumberConstants.LOCKED_TX_TIMEOUT_SECONDS;

import java.util.List;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.common.service.CommonMemberService;
import com.together.buytogether.common.utils.ResponseDTO;
import com.together.buytogether.enroll.domain.Enroll;
import com.together.buytogether.enroll.domain.EnrollRepository;
import com.together.buytogether.enroll.dto.request.JoinEnrollDTO;
import com.together.buytogether.enroll.dto.response.JoinEnrollResponseDTO;
import com.together.buytogether.enroll.dto.response.RecentEnrollInfoDto;
import com.together.buytogether.member.domain.Member;
import com.together.buytogether.product.domain.Product;
import com.together.buytogether.product.domain.ProductRepository;

@Service
public class EnrollService {
	private final CommonMemberService commonMemberService;
	private final ProductRepository productRepository;
	private final EnrollRepository enrollRepository;

	public EnrollService(
		CommonMemberService commonMemberService,
		ProductRepository productRepository,
		EnrollRepository enrollRepository) {
		this.commonMemberService = commonMemberService;
		this.productRepository = productRepository;
		this.enrollRepository = enrollRepository;
	}

	@Transactional(timeout = LOCKED_TX_TIMEOUT_SECONDS)
	public ResponseDTO<JoinEnrollResponseDTO> joinBuying(Long memberId, JoinEnrollDTO joinEnrollDTO) {
		Member member = commonMemberService.getMember(memberId);
		Product product = productRepository.getByProductId(joinEnrollDTO.productId());
		if (isAlreadyEnrolled(memberId, joinEnrollDTO.productId())) {
			throw new CustomException(ErrorCode.ENROLL_ALREADY_DONE);
		}
		product.validateJoinable(joinEnrollDTO.quantity());
		increaseSoldQuantityIfJoinable(joinEnrollDTO.productId(), joinEnrollDTO.quantity());
		Enroll savedEnroll = saveUniqueEnroll(new Enroll(member, product, joinEnrollDTO.quantity()));
		return ResponseDTO.successResult(JoinEnrollResponseDTO.builder()
			.productId(product.getProductId())
			.productTitle(product.getTitle())
			.enrollId(savedEnroll.getEnrollId())
			.memberName(member.getName())
			.memberId(memberId)
			.sellerName(product.getMember().getName())
			.joinedAt(savedEnroll.getCreatedAt())
			.build());
	}

	@Transactional(timeout = LOCKED_TX_TIMEOUT_SECONDS)
	public ResponseDTO<String> cancelBuying(Long memberId, Long enrollId) {
		Enroll enroll = enrollRepository.getEnroll(enrollId);
		validateCancellation(memberId, enroll);
		productRepository.decreaseSoldQuantity(enroll.getProduct().getProductId(), enroll.getQuantity());
		deleteEnroll(enrollId);
		return ResponseDTO.successResult("구매가 취소되셨습니다");
	}

	public ResponseDTO<List<RecentEnrollInfoDto>> getRecentEnrolls(Long memberId) {
		return ResponseDTO.successResult(enrollRepository.getRecentEnrolls(memberId));
	}

	private boolean isAlreadyEnrolled(Long memberId, Long productId) {
		return enrollRepository.findByMemberIdAndProductId(memberId, productId).isPresent();
	}

	private void increaseSoldQuantityIfJoinable(Long productId, Long quantity) {
		if (productRepository.increaseSoldQuantityIfJoinable(productId, quantity) == 0) {
			throw new CustomException(ErrorCode.PRODUCT_QUANTITY_EXCEEDED);
		}
	}

	private Enroll saveUniqueEnroll(Enroll enroll) {
		try {
			return enrollRepository.save(enroll);
		} catch (DataIntegrityViolationException e) {
			throw new CustomException(ErrorCode.ENROLL_ALREADY_DONE);
		}
	}

	private void deleteEnroll(Long enrollId) {
		if (enrollRepository.deleteByEnrollId(enrollId) == 0) {
			throw new CustomException(ErrorCode.ENROLL_NOT_FOUND);
		}
	}

	private void validateCancellation(Long memberId, Enroll enroll) {
		if (!enroll.getMember().getMemberId().equals(memberId)) {
			throw new CustomException(ErrorCode.IS_NOT_OWNER);
		}
	}

}
