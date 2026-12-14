package com.hakira.ledger.entry.service.impl;

import com.hakira.ledger.entry.mapper.AgingMapper;
import com.hakira.ledger.entry.pojo.AgingLayer;
import com.hakira.ledger.entry.pojo.AgingRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 账龄 FIFO 计算器：贷方（收款/核销/收回）优先冲减最早的借方余额。
 * 应收：借方为余额增加、贷方为减少；应付相反。
 *
 * @author hakiraKafka
 */
@Component
@RequiredArgsConstructor
public class AgingFifoCalculator {

    private final AgingMapper agingMapper;

    public List<AgingLayer> calculate(String dimension, String subjectCode,
                                      LocalDate asOfDate, boolean receivable) {
        List<AgingRow> rows = agingMapper.selectAgingDetails(dimension, subjectCode, asOfDate);
        Map<String, List<AgingRow>> byPartner = rows.stream()
                .collect(Collectors.groupingBy(AgingRow::getValueCode,
                        LinkedHashMap::new, Collectors.toList()));

        List<AgingLayer> result = new ArrayList<>();
        for (Map.Entry<String, List<AgingRow>> entry : byPartner.entrySet()) {
            String partnerCode = entry.getKey();
            String partnerName = entry.getValue().get(0).getValueName();

            // 同日借贷先净额化，避免“收回恢复+收款”同日互相冲抵错位
            Map<LocalDate, BigDecimal> netByDate = new TreeMap<>();
            for (AgingRow row : entry.getValue()) {
                BigDecimal debit = nz(row.getDebitAmount());
                BigDecimal credit = nz(row.getCreditAmount());
                BigDecimal net = receivable ? debit.subtract(credit) : credit.subtract(debit);
                netByDate.merge(row.getEntryDate(), net, BigDecimal::add);
            }

            Deque<AgingLayer> layers = new ArrayDeque<>();
            for (Map.Entry<LocalDate, BigDecimal> day : netByDate.entrySet()) {
                BigDecimal net = day.getValue();
                if (net.signum() > 0) {
                    layers.addLast(new AgingLayer(partnerCode, partnerName, day.getKey(), net));
                } else if (net.signum() < 0) {
                    BigDecimal remain = net.negate();
                    while (remain.signum() > 0 && !layers.isEmpty()) {
                        AgingLayer first = layers.peekFirst();
                        BigDecimal take = first.getAmount().min(remain);
                        first.setAmount(first.getAmount().subtract(take));
                        remain = remain.subtract(take);
                        if (first.getAmount().signum() == 0) {
                            layers.pollFirst();
                        }
                    }
                }
            }
            result.addAll(layers);
        }
        return result;
    }

    private BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
