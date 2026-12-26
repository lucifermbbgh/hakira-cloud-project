package com.hakira.ledger.flink.job;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/** REPLAY 起止 offset JSON 解析/序列化 + LIVE 启动位点探测（committed/earliest）。 */
public final class KafkaOffsets {
    public static final List<String> TOPICS = Collections.unmodifiableList(Arrays.asList("trade-events", "audit-events"));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private KafkaOffsets() {}

    public static class LiveOffsets implements Serializable {
        private static final long serialVersionUID = 1L;
        public final String committedJson;
        public final String startJson;

        public LiveOffsets(String committedJson, String startJson) {
            this.committedJson = committedJson;
            this.startJson = startJson;
        }
    }

    /** 解析 {"topic":[{"partition":0,"offset":120}]}。 */
    public static Map<TopicPartition, Long> parseOffsets(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            if (root == null || !root.isObject()) throw new IllegalArgumentException("offsets JSON must be an object");
            Map<TopicPartition, Long> out = new LinkedHashMap<>();
            Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> en = fields.next();
                String topic = en.getKey();
                JsonNode arr = en.getValue();
                if (arr == null || !arr.isArray()) throw new IllegalArgumentException("topic " + topic + " must map to an array");
                for (JsonNode n : arr) {
                    if (!n.has("partition") || !n.has("offset")) {
                        throw new IllegalArgumentException("each offset needs partition and offset");
                    }
                    int partition = n.get("partition").asInt(-1);
                    long offset = n.get("offset").asLong(-1L);
                    if (partition < 0 || offset < 0) throw new IllegalArgumentException("partition/offset must be >= 0");
                    out.put(new TopicPartition(topic, partition), offset);
                }
            }
            if (out.isEmpty()) throw new IllegalArgumentException("offsets JSON is empty");
            return out;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid offsets JSON: " + e.getMessage(), e);
        }
    }

    public static String toOffsetJson(Map<TopicPartition, Long> map) {
        ObjectNode root = MAPPER.createObjectNode();
        TreeMap<String, List<Map.Entry<TopicPartition, Long>>> grouped = new TreeMap<>();
        for (Map.Entry<TopicPartition, Long> en : map.entrySet()) {
            grouped.computeIfAbsent(en.getKey().topic(), k -> new ArrayList<>()).add(en);
        }
        for (Map.Entry<String, List<Map.Entry<TopicPartition, Long>>> g : grouped.entrySet()) {
            g.getValue().sort(Comparator.comparingInt(e -> e.getKey().partition()));
            ArrayNode arr = root.putArray(g.getKey());
            for (Map.Entry<TopicPartition, Long> en : g.getValue()) {
                ObjectNode n = arr.addObject();
                n.put("partition", en.getKey().partition());
                n.put("offset", en.getValue());
            }
        }
        return root.toString();
    }

    /** LIVE 启动探测：group committed offsets（可能为空）+ 实际起点（committed 否则 earliest）。 */
    public static LiveOffsets probeLive(String bootstrap, String group) {
        Properties props = new Properties();
        props.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        props.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 10000);
        props.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 15000);
        try (AdminClient admin = AdminClient.create(props)) {
            Map<String, TopicDescription> desc = admin.describeTopics(TOPICS).allTopicNames().get(20, TimeUnit.SECONDS);
            List<TopicPartition> tps = new ArrayList<>();
            for (String topic : TOPICS) {
                TopicDescription td = desc.get(topic);
                if (td == null) continue;
                td.partitions().forEach(p -> tps.add(new TopicPartition(topic, p.partition())));
            }
            tps.sort(Comparator.comparing(TopicPartition::topic).thenComparingInt(TopicPartition::partition));
            Map<TopicPartition, OffsetAndMetadata> committed = new LinkedHashMap<>();
            try {
                committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(20, TimeUnit.SECONDS);
            } catch (Exception ignore) {
                committed = Collections.emptyMap();
            }
            Map<TopicPartition, OffsetSpec> req = new HashMap<>();
            for (TopicPartition tp : tps) req.put(tp, OffsetSpec.earliest());
            Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> earliest = admin.listOffsets(req).all().get(20, TimeUnit.SECONDS);
            Map<TopicPartition, Long> committedMap = new LinkedHashMap<>();
            Map<TopicPartition, Long> startMap = new LinkedHashMap<>();
            for (TopicPartition tp : tps) {
                OffsetAndMetadata om = committed.get(tp);
                long start;
                if (om != null && om.offset() >= 0) {
                    committedMap.put(tp, om.offset());
                    start = om.offset();
                } else {
                    ListOffsetsResult.ListOffsetsResultInfo info = earliest.get(tp);
                    start = info == null ? 0L : info.offset();
                }
                startMap.put(tp, start);
            }
            return new LiveOffsets(committedMap.isEmpty() ? null : toOffsetJson(committedMap), toOffsetJson(startMap));
        } catch (Exception e) {
            throw new IllegalStateException("probeLive failed: " + e.getMessage(), e);
        }
    }
}
