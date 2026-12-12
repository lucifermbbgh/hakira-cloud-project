package com.hakira.ledger.entry.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.entry.pojo.ReportLayoutLine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 读取 quant-cas-v1 lines.json 行次清单。
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class ReportLayoutCatalog {

    private final ObjectMapper objectMapper;

    @Value("${report.template.dir:file/report-templates/quant-cas-v1}")
    private String templateDir;

    private volatile List<ReportLayoutLine> lines;

    public List<ReportLayoutLine> bySheet(String sheet) {
        ensureLoaded();
        return lines.stream().filter(line -> sheet.equals(line.getSheet())).collect(Collectors.toList());
    }

    private void ensureLoaded() {
        if (lines != null) {
            return;
        }
        synchronized (this) {
            if (lines != null) {
                return;
            }
            Path path = Paths.get(templateDir, "lines.json");
            try {
                lines = objectMapper.readValue(Files.readAllBytes(path),
                        new TypeReference<List<ReportLayoutLine>>() {});
                log.info("报表模板行次加载完成: path={}, lines={}", path, lines.size());
            } catch (Exception e) {
                throw new IllegalStateException("报表模板行次加载失败: " + path, e);
            }
        }
    }
}
