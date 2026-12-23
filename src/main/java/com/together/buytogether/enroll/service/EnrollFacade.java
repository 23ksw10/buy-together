package com.together.buytogether.enroll.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.together.buytogether.common.utils.ResponseDTO;
import com.together.buytogether.enroll.dto.request.JoinEnrollDTO;
import com.together.buytogether.enroll.dto.response.JoinEnrollResponseDTO;
import com.together.buytogether.enroll.dto.response.RecentEnrollInfoDto;
import com.together.buytogether.product.service.ProductLock;

@Service
public class EnrollFacade {

	private final EnrollService enrollService;
	private final ProductLock productLock;

	public EnrollFacade(EnrollService enrollService, ProductLock productLock) {
		this.enrollService = enrollService;
		this.productLock = productLock;
	}

	public ResponseDTO<JoinEnrollResponseDTO> joinBuying(Long memberId, JoinEnrollDTO joinEnrollDTO) {
		return productLock.execute(joinEnrollDTO.productId(),
			() -> enrollService.joinBuying(memberId, joinEnrollDTO));
	}

	public ResponseDTO<String> cancelBuying(Long memberId, Long enrollId) {
		// 락 키는 실제로 수정될 상품에서 얻는다. 참여의 상품은 바뀌지 않으므로 락 밖에서 조회해도 안전하다.
		Long productId = enrollService.getEnrolledProductId(enrollId);
		return productLock.execute(productId, () -> enrollService.cancelBuying(memberId, enrollId));
	}

	public ResponseDTO<List<RecentEnrollInfoDto>> getRecentEnrolls(Long memberId) {
		return enrollService.getRecentEnrolls(memberId);
	}
}
