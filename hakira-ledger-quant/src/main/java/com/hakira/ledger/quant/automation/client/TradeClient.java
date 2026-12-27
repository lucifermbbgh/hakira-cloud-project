package com.hakira.ledger.quant.automation.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** A3→trade 内部直连客户端（不直接写 trade 表）。 */
@Component
public class TradeClient {
    private final RestTemplate rest;
    private final ObjectMapper om;
    private final String baseUrl;
    public TradeClient(@Value("${a3.trade.base-url:http://trade:9040}") String baseUrl,
                       @Value("${a3.http.connect-timeout-ms:3000}") int connectMs,
                       @Value("${a3.http.read-timeout-ms:30000}") int readMs, ObjectMapper om) {
        this.baseUrl = baseUrl; this.om = om;
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(connectMs); f.setReadTimeout(readMs);
        this.rest = new RestTemplate(f);
    }
    private HttpHeaders headers() {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-User-Name", A3Constants.SYSTEM_DAILY); h.set("X-User-Roles", "TRADE_ORDER");
        return h;
    }
    private Map<String,Object> parse(byte[] response) {
        if (response == null || response.length == 0) return new LinkedHashMap<>();
        try { return om.readValue(response, new TypeReference<LinkedHashMap<String,Object>>(){}); }
        catch (Exception e) { throw ResearchSupport.bad("TRADE_BAD_RESPONSE", e.getMessage()); }
    }
    public Map<String,Object> executeOrders(LocalDate tradeDate) {
        try {
            byte[] b = rest.exchange(baseUrl + "/trade/orders/execute?tradeDate=" + tradeDate, HttpMethod.POST,
                    new HttpEntity<>(headers()), byte[].class).getBody();
            Map<String,Object> r = parse(b);
            if (!"0".equals(String.valueOf(r.get("resultCode"))) && !"0".equals(String.valueOf(r.get("code"))) &&
                    r.get("resultCode") != null) throw ResearchSupport.bad("TRADE_EXECUTE_FAILED", String.valueOf(r.get("errorInfo")));
            return castMap(r.get("data"));
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("TRADE_EXECUTE_FAILED", e.getMessage()); }
    }
    /** 返回原始响应 map（resultCode=0 成功/1 业务拒绝），IO/5xx 抛 UPSTREAM 异常。 */
    public Map<String,Object> createOrder(Map<String,Object> body) {
        try {
            byte[] b = rest.exchange(baseUrl + "/trade/orders", HttpMethod.POST,
                    new HttpEntity<>(body, headers()), byte[].class).getBody();
            return parse(b);
        } catch (RuntimeException e) { throw ResearchSupport.bad("ORDER_CREATE_UPSTREAM_ERROR", e.getMessage()); }
        catch (Exception e) { throw ResearchSupport.bad("ORDER_CREATE_UPSTREAM_ERROR", e.getMessage()); }
    }
    public Map<String,Object> reconcile(String accountId) {
        try {
            byte[] b = rest.exchange(baseUrl + "/trade/reconcile?accountId=" + accountId, HttpMethod.GET,
                    new HttpEntity<>(headers()), byte[].class).getBody();
            Map<String,Object> r = parse(b);
            if (r.get("resultCode") != null && !"0".equals(String.valueOf(r.get("resultCode"))))
                throw ResearchSupport.bad("TRADE_RECONCILE_UNAVAILABLE", String.valueOf(r.get("errorInfo")));
            return castMap(r.get("data"));
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("TRADE_RECONCILE_UNAVAILABLE", e.getMessage()); }
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> castMap(Object o) { return o instanceof Map ? (Map<String,Object>) o : new LinkedHashMap<>(); }
}
