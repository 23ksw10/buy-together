package com.together.buytogether.product.service;

import static com.together.buytogether.common.lock.LockNumberConstants.LOCK_WAIT_MILLI_SECOND;

import java.util.function.Supplier;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.common.lock.DistributedLockFacade;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

// 상품 행을 고치는 요청(참여, 취소, 판매자의 수정과 삭제)은 모두 이 락을 거쳐야 서로 덮어쓰지 않는다
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductLock {

	private final DistributedLockFacade distributedLockFacade;

	public <T> T execute(Long productId, Supplier<T> action) {
		try {
			return distributedLockFacade.executeWithLock("enroll_lock_" + productId, LOCK_WAIT_MILLI_SECOND, action);
		} catch (ConcurrencyFailureException e) {
			log.warn("락으로 막지 못한 동시 수정이 롤백됐다. productId={}", productId, e);
			throw new CustomException(ErrorCode.LOCK_ACQUISITION_FAILED);
		}
	}
}
