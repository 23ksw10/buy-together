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
		return enrollService.cancelBuying(memberId, enrollId);
	}

	public ResponseDTO<List<RecentEnrollInfoDto>> getRecentEnrolls(Long memberId) {
		return enrollService.getRecentEnrolls(memberId);
	}
}
