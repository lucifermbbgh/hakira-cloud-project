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

import java.util.LinkedHashMap;
import java.util.Map;

/** A3→entry 内部直连客户端（链校验/锚定/对账）。 */
@Component
public class EntryClient {
    private final RestTemplate rest;
    private final ObjectMapper om;
    private final String baseUrl;
    public EntryClient(@Value("${a3.entry.base-url:http://entry:9020}") String baseUrl,
                       @Value("${a3.http.connect-timeout-ms:3000}") int connectMs,
                       @Value("${a3.http.read-timeout-ms:30000}") int readMs, ObjectMapper om) {
        this.baseUrl = baseUrl; this.om = om;
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(connectMs); f.setReadTimeout(readMs);
        this.rest = new RestTemplate(f);
    }
    private HttpHeaders headers() {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-User-Name", A3Constants.SYSTEM_DAILY); h.set("X-User-Roles", "CHAIN_OPERATOR,CHAIN_VIEW");
        return h;
    }
    private Map<String,Object> parse(byte[] response) {
        if (response == null || response.length == 0) return new LinkedHashMap<>();
        try { return om.readValue(response, new TypeReference<LinkedHashMap<String,Object>>(){}); }
        catch (Exception e) { throw ResearchSupport.bad("ENTRY_BAD_RESPONSE", e.getMessage()); }
    }
    private Map<String,Object> data(byte[] b) {
        Map<String,Object> r = parse(b);
        if (r.get("resultCode") != null && !"0".equals(String.valueOf(r.get("resultCode"))))
            throw ResearchSupport.bad("CHAIN_UPSTREAM_ERROR", String.valueOf(r.get("errorInfo")));
        return r.get("data") instanceof Map ? castMap(r.get("data")) : new LinkedHashMap<>();
    }
    public Map<String,Object> verifyChain() {
        try {
            byte[] b = rest.exchange(baseUrl + "/chain/verify", HttpMethod.GET, new HttpEntity<>(headers()), byte[].class).getBody();
            return data(b);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("CHAIN_UPSTREAM_ERROR", e.getMessage()); }
    }
    public Map<String,Object> anchor(Map<String,Object> body) {
        try {
            byte[] b = rest.exchange(baseUrl + "/chain/anchor", HttpMethod.POST, new HttpEntity<>(body, headers()), byte[].class).getBody();
            return data(b);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("CHAIN_UPSTREAM_ERROR", e.getMessage()); }
    }
    public Map<String,Object> reconcileChain() {
        try {
            byte[] b = rest.exchange(baseUrl + "/chain/reconcile", HttpMethod.POST, new HttpEntity<>(headers()), byte[].class).getBody();
            return data(b);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("CHAIN_UPSTREAM_ERROR", e.getMessage()); }
    }
    public Map<String,Object> voucherProof(String entryId) {
        try {
            byte[] b = rest.exchange(baseUrl + "/chain/records/VOUCHER/" + entryId, HttpMethod.GET, new HttpEntity<>(headers()), byte[].class).getBody();
            return data(b);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("CHAIN_UPSTREAM_ERROR", e.getMessage()); }
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> castMap(Object o) { return o instanceof Map ? (Map<String,Object>) o : new LinkedHashMap<>(); }
}
