package com.hakira.ledger.quant.config;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** PHASE2-18 量化研究域统一异常处理（同 trade：BizException → resultCode=1）。 */
@RestControllerAdvice
@Slf4j
public class QuantExceptionHandler {

    @ExceptionHandler(BizException.class)
    public Result<?> handleBiz(BizException e) {
        log.warn("量化业务异常: code={}, msg={}", e.getErrorCode(), e.getMessage());
        return Result.returnFail(e.getErrorCode(), e.getMessage());
    }

    /** PHASE3-03：参数格式/请求体解析失败统一 1000（不返回 500/88888）。 */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class, BindException.class})
    public Result<?> handleBadRequest(Exception e) {
        log.warn("量化参数错误: {}", e.getMessage());
        String msg = e.getMessage();
        if (msg != null && msg.length() > 200) msg = msg.substring(0, 200);
        return Result.returnFail(BizErrorCode.BIZ_ERROR.getCode(), "参数错误" + (msg == null ? "" : ": " + msg));
    }

    /** PHASE3-03：只读子查询失败 → 1000（不让单类降级、不返回 88888）。 */
    @ExceptionHandler(DataAccessException.class)
    public Result<?> handleDataAccess(DataAccessException e) {
        log.error("量化数据访问异常", e);
        Throwable cause = e.getMostSpecificCause();
        String msg = cause == null || cause.getMessage() == null ? e.getClass().getSimpleName() : cause.getMessage();
        if (msg.length() > 200) msg = msg.substring(0, 200);
        return Result.returnFail(BizErrorCode.BIZ_ERROR.getCode(), "查询失败: " + msg);
    }

    @ExceptionHandler(Exception.class)
    public Result<?> handleOther(Exception e) {
        log.error("量化系统异常", e);
        return Result.returnUnknown("88888", "系统异常: " + e.getMessage());
    }
}
