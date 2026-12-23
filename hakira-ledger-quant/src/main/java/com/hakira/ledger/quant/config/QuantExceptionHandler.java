package com.hakira.ledger.quant.config;

import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** PHASE2-18 量化研究域统一异常处理（同 trade：BizException → resultCode=1）。 */
@RestControllerAdvice
@Slf4j
public class QuantExceptionHandler {
    @ExceptionHandler(BizException.class)
    public Result<?> handleBiz(BizException e) {
        log.warn("量化业务异常: code={}, msg={}", e.getErrorCode(), e.getMessage());
        return Result.returnFail(e.getErrorCode(), e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public Result<?> handleOther(Exception e) {
        log.error("量化系统异常", e);
        return Result.returnUnknown("88888", "系统异常: " + e.getMessage());
    }
}
