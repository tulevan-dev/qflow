package com.qflow.gateway.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayCorrelationFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(GatewayCorrelationFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {

        String id = RequestCorrelation.getOrCreateId(exchange);

        // từ req tạo 1 bản sao mới để tùy chỉnh
        var request =
                exchange.getRequest()
                        .mutate()
                        .headers(h -> h.set(RequestCorrelation.HEADER, id))
                        .build();

        // tạo exchange mới sử dụng request vừa cập nhật
        var updated = exchange.mutate().request(request).build();

        updated.getResponse()
                .beforeCommit(() ->
                        Mono.fromRunnable(() -> {
                            updated.getResponse().getHeaders().set(RequestCorrelation.HEADER, id);
                            var status = updated.getResponse().getStatusCode();
                            log.atInfo()
                                    .addKeyValue("correlationId", id)
                                    .addKeyValue("method", request.getMethod().name())
                                    .addKeyValue("path", request.getPath().value())
                                    .addKeyValue(
                                            "status",
                                            status != null ? status.value() : HttpStatus.OK.value())
                                    .log("request completed");
                        }));

        return chain.filter(updated).contextWrite(ctx -> ctx.put("correlationId", id));
    }
}
