package com.together.buytogether.common.execption;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;
import com.together.buytogether.common.error.ErrorResponse;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class CommonExceptionHandler {

    @ExceptionHandler(CustomException.class)
    public final ResponseEntity<ErrorResponse> handleNotExistedUserException(CustomException ex) {
        return ErrorResponse.toResponseEntity(ex.getErrorCode());
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    public final ResponseEntity<ErrorResponse> handleDatabaseLockFailure(PessimisticLockingFailureException ex) {
        return ErrorResponse.toResponseEntity(ErrorCode.LOCK_ACQUISITION_FAILED);
    }
}
