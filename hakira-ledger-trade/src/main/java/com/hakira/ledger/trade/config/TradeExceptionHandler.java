package com.hakira.ledger.trade.config;

import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 交易域统一异常处理
 */
@RestControllerAdvice
@Slf4j
public class TradeExceptionHandler {

    @ExceptionHandler(BizException.class)
    public Result<?> handleBiz(BizException e) {
        log.warn("交易业务异常: code={}, msg={}", e.getErrorCode(), e.getMessage());
        return Result.returnFail(e.getErrorCode(), e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public Result<?> handleOther(Exception e) {
        log.error("交易系统异常", e);
        return Result.returnUnknown("88888", "系统异常: " + e.getMessage());
    }
}
