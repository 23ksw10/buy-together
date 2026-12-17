package com.together.buytogether.enroll.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.together.buytogether.common.utils.ResponseDTO;
import com.together.buytogether.enroll.dto.request.JoinEnrollDTO;
import com.together.buytogether.enroll.dto.response.JoinEnrollResponseDTO;
import com.together.buytogether.enroll.dto.response.RecentEnrollInfoDto;

@Service
public class EnrollFacade {

	private final EnrollService enrollService;

	public EnrollFacade(EnrollService enrollService) {
		this.enrollService = enrollService;
	}

	public ResponseDTO<JoinEnrollResponseDTO> joinBuying(Long memberId, JoinEnrollDTO joinEnrollDTO) {
		return enrollService.joinBuying(memberId, joinEnrollDTO);
	}

	public ResponseDTO<String> cancelBuying(Long memberId, Long enrollId) {
		// 잠글 상품을 트랜잭션 밖에서 먼저 조회해야 상품 잠금이 트랜잭션의 첫 읽기가 된다. 참여의 상품은 바뀌지 않는다.
		Long productId = enrollService.getEnrolledProductId(enrollId);
		return enrollService.cancelBuying(memberId, enrollId, productId);
	}

	public ResponseDTO<List<RecentEnrollInfoDto>> getRecentEnrolls(Long memberId) {
		return enrollService.getRecentEnrolls(memberId);
	}
}
