package com.together.buytogether.enroll.service;

import static com.together.buytogether.common.lock.LockNumberConstants.*;

import java.util.List;

import org.springframework.stereotype.Service;

import com.together.buytogether.common.lock.OptimisticLockFacade;
import com.together.buytogether.common.utils.ResponseDTO;
import com.together.buytogether.enroll.dto.request.JoinEnrollDTO;
import com.together.buytogether.enroll.dto.response.JoinEnrollResponseDTO;
import com.together.buytogether.enroll.dto.response.RecentEnrollInfoDto;

@Service
public class EnrollFacade {

	private final EnrollService enrollService;
	private final OptimisticLockFacade optimisticLockFacade;

	public EnrollFacade(EnrollService enrollService, OptimisticLockFacade optimisticLockFacade) {
		this.enrollService = enrollService;
		this.optimisticLockFacade = optimisticLockFacade;
	}

	public ResponseDTO<JoinEnrollResponseDTO> joinBuying(Long memberId, JoinEnrollDTO joinEnrollDTO) {
		return optimisticLockFacade.executeWithRetry(LOCK_WAIT_MILLI_SECOND,
			() -> enrollService.joinBuying(memberId, joinEnrollDTO));
	}

	public ResponseDTO<String> cancelBuying(Long memberId, Long enrollId) {
		return optimisticLockFacade.executeWithRetry(LOCK_WAIT_MILLI_SECOND,
			() -> enrollService.cancelBuying(memberId, enrollId));
	}

	public ResponseDTO<List<RecentEnrollInfoDto>> getRecentEnrolls(Long memberId) {
		return enrollService.getRecentEnrolls(memberId);
	}
}
