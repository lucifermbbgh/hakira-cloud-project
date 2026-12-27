package com.hakira.ledger.spark.r2.support;

/** R2 作业内可带稳定 errorCode 的业务失败。 */
public class R2JobException extends RuntimeException {
    private final String errorCode;

    public R2JobException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public R2JobException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() { return errorCode; }
}
