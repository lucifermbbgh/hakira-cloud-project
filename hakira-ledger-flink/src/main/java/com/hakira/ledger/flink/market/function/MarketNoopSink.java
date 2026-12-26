package com.hakira.ledger.flink.market.function;

import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;

/** 公告分支的终止 sink：AnnouncementLinkFunction 只做 DB 幂等写入、不向下游发记录；保留 sink 使该分支进入 JobGraph。 */
public class MarketNoopSink<T> extends RichSinkFunction<T> {
    private static final long serialVersionUID = 1L;
    @Override public void invoke(T value, Context context) { }
}
