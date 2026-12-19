package com.together.buytogether.common.lock;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;

@Service
public class OptimisticLockFacade {

	public <T> T executeWithRetry(long timeoutMilliSecond, Supplier<T> action) {
		long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMilliSecond);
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
