package com.hakira.ledger.flink.market.job;

import com.hakira.ledger.flink.job.KafkaOffsets;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/** B2 LIVE 启动位点探测（market-quote / announcement-events）：committed 优先，否则 latest/earliest。 */
public final class MarketKafkaProbe {
    private MarketKafkaProbe() {}

    public static class LiveStart {
        public String committedJson;
        public String startJson;
        public boolean freshStart;
    }

    public static LiveStart probeLive(String bootstrap, String group, String startPolicy) {
        Properties props = new Properties();
        props.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        props.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 10000);
        props.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 15000);
        try (AdminClient admin = AdminClient.create(props)) {
            Map<String, TopicDescription> desc = admin.describeTopics(MarketTopics.TOPICS).allTopicNames().get(20, TimeUnit.SECONDS);
            List<TopicPartition> tps = new ArrayList<>();
            for (String topic : MarketTopics.TOPICS) {
                TopicDescription td = desc.get(topic);
                if (td == null) continue;
                td.partitions().forEach(p -> tps.add(new TopicPartition(topic, p.partition())));
            }
            tps.sort(Comparator.comparing(TopicPartition::topic).thenComparingInt(TopicPartition::partition));
            Map<TopicPartition, OffsetAndMetadata> committed;
            try {
                committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(20, TimeUnit.SECONDS);
            } catch (Exception ignore) {
                committed = new LinkedHashMap<>();
            }
            if (committed == null) committed = new LinkedHashMap<>();
            boolean earliest = "earliest".equals(startPolicy);
            Map<TopicPartition, OffsetSpec> req = new HashMap<>();
            for (TopicPartition tp : tps) {
                OffsetAndMetadata om = committed.get(tp);
                if (om == null || om.offset() < 0) req.put(tp, earliest ? OffsetSpec.earliest() : OffsetSpec.latest());
            }
            Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> resolved = new HashMap<>();
            if (!req.isEmpty()) resolved = admin.listOffsets(req).all().get(20, TimeUnit.SECONDS);
            Map<TopicPartition, Long> committedMap = new LinkedHashMap<>();
            Map<TopicPartition, Long> startMap = new LinkedHashMap<>();
            for (TopicPartition tp : tps) {
                OffsetAndMetadata om = committed.get(tp);
                if (om != null && om.offset() >= 0) {
                    committedMap.put(tp, om.offset());
                    startMap.put(tp, om.offset());
                } else {
                    ListOffsetsResult.ListOffsetsResultInfo info = resolved.get(tp);
                    startMap.put(tp, info == null ? 0L : info.offset());
                }
            }
            LiveStart out = new LiveStart();
            out.committedJson = committedMap.isEmpty() ? null : KafkaOffsets.toOffsetJson(committedMap);
            out.startJson = KafkaOffsets.toOffsetJson(startMap);
            out.freshStart = committedMap.isEmpty();
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("market probeLive failed: " + e.getMessage(), e);
        }
    }
}
