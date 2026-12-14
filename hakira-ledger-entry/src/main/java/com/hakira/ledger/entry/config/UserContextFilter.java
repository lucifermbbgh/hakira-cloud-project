package com.hakira.ledger.entry.config;

import com.hakira.common.context.UserContext;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 从网关注入的 X-User-Name 读取当前操作人，写入 ThreadLocal 供审计日志使用
 *
 * @author hakiraKafka
 */
@Component
@Order(1)
public class UserContextFilter implements Filter {

    private static final String HEADER_USER = "X-User-Name";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String user = null;
        if (request instanceof HttpServletRequest httpRequest) {
            user = httpRequest.getHeader(HEADER_USER);
        }
        if (user != null && !user.isEmpty()) {
            UserContext.set(user);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }
}
