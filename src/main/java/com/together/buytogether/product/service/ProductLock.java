package com.together.buytogether.product.service;

import static com.together.buytogether.common.lock.LockNumberConstants.LOCK_WAIT_MILLI_SECOND;

import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.together.buytogether.common.lock.DistributedLockFacade;

import lombok.RequiredArgsConstructor;

// 상품 행을 고치는 요청(참여, 취소, 판매자의 수정과 삭제)은 모두 이 락을 거쳐야 서로 덮어쓰지 않는다
@Component
@RequiredArgsConstructor
public class ProductLock {

	private final DistributedLockFacade distributedLockFacade;

	public <T> T execute(Long productId, Supplier<T> action) {
		return distributedLockFacade.executeWithLock("enroll_lock_" + productId, LOCK_WAIT_MILLI_SECOND, action);
	}
}
