package com.together.buytogether.common.lock;

import java.time.Duration;
import java.util.function.Supplier;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;

@Service
public class OptimisticLockFacade {

	static final Duration RETRY_TIME_LIMIT = Duration.ofSeconds(3);

	public <T> T executeWithRetry(Supplier<T> action) {
		long deadline = System.nanoTime() + RETRY_TIME_LIMIT.toNanos();
		while (true) {
			try {
				return action.get();
			} catch (OptimisticLockingFailureException e) {
				if (System.nanoTime() >= deadline) {
					throw new CustomException(ErrorCode.LOCK_ACQUISITION_FAILED);
				}
			}
		}
	}
}
