package com.together.buytogether.common.lock;

import static com.together.buytogether.common.lock.OptimisticLockFacade.RETRY_TIME_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;

class OptimisticLockFacadeTest {

	private final OptimisticLockFacade optimisticLockFacade = new OptimisticLockFacade();
	private final AtomicInteger attempts = new AtomicInteger();

	@Test
	@DisplayName("버전 충돌이 나면 다시 시도하고, 성공한 시도의 결과를 돌려준다")
	void retriesOnVersionConflict() {
		String result = optimisticLockFacade.executeWithRetry(() -> {
			if (attempts.incrementAndGet() < 3) {
				throw new OptimisticLockingFailureException("version conflict");
			}
			return "success";
		});

		assertThat(result).isEqualTo("success");
		assertThat(attempts.get()).isEqualTo(3);
	}

	// 참여는 쓰기 순서를 맞춰 정상 경합에서는 데드락이 나지 않으므로, 데드락이 나면 재시도로 덮지 않고 드러나게 한다
	@Test
	@DisplayName("버전 충돌이 아닌 예외는 다시 시도하지 않고 그대로 전달한다")
	void doesNotRetryOtherFailures() {
		assertThatThrownBy(() -> optimisticLockFacade.executeWithRetry(() -> {
			attempts.incrementAndGet();
			throw new CannotAcquireLockException("deadlock");
		})).isInstanceOf(CannotAcquireLockException.class);

		assertThat(attempts.get()).isEqualTo(1);
	}

	@Test
	@DisplayName("제한 시간 안에 성공하지 못하면 일시적 처리 불가(503) 예외로 끝난다")
	void failsWithServiceUnavailableWhenTimeoutRunsOut() {
		long startedAt = System.currentTimeMillis();

		assertThatThrownBy(() -> optimisticLockFacade.executeWithRetry(() -> {
			attempts.incrementAndGet();
			throw new OptimisticLockingFailureException("version conflict");
		})).isInstanceOfSatisfying(CustomException.class, e ->
			assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOCK_ACQUISITION_FAILED));

		assertThat(attempts.get()).isGreaterThan(1);
		assertThat(System.currentTimeMillis() - startedAt).isGreaterThanOrEqualTo(RETRY_TIME_LIMIT.toMillis());
	}
}
