package com.company.gateway.filter;

import com.company.gateway.config.GatewaySecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.Principal;
import java.util.UUID;

@Component
public class CorrelationAndGatewaySecretFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(CorrelationAndGatewaySecretFilter.class);
    private static final String CORRELATION_HEADER = "X-Correlation-Id";
    private static final String GATEWAY_SECRET_HEADER = "X-Gateway-Secret";
    private static final String USER_ID_HEADER = "X-User-Id";

    private final GatewaySecurityProperties props;

    public CorrelationAndGatewaySecretFilter(GatewaySecurityProperties props) {
        this.props = props;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        long startMs = System.currentTimeMillis();
        String incomingId = exchange.getRequest().getHeaders().getFirst(CORRELATION_HEADER);
        String correlationId = (incomingId != null && !incomingId.isBlank())
                ? incomingId
                : UUID.randomUUID().toString();

        return exchange.getPrincipal()
                .map(Principal::getName)
                .defaultIfEmpty("")
                .flatMap(userId -> {
                    ServerHttpRequest mutated = exchange.getRequest().mutate()
                            .headers(h -> {
                                // Strip any untrusted external headers before injecting gateway-trusted ones
                                h.remove(GATEWAY_SECRET_HEADER);
                                h.remove(USER_ID_HEADER);
                                h.set(CORRELATION_HEADER, correlationId);
                                if (props.getSharedSecret() != null && !props.getSharedSecret().isBlank()) {
                                    h.set(GATEWAY_SECRET_HEADER, props.getSharedSecret());
                                }
                                if (!userId.isBlank()) {
                                    h.set(USER_ID_HEADER, userId);
                                }
                            })
                            .build();

                    exchange.getResponse().getHeaders().set(CORRELATION_HEADER, correlationId);

                    return chain.filter(exchange.mutate().request(mutated).build())
                            .doFinally(signal -> {
                                long elapsedMs = System.currentTimeMillis() - startMs;
                                var status = exchange.getResponse().getStatusCode();
                                log.info("[{}] {} {} (user={}) -> {} ({}ms)",
                                        correlationId,
                                        mutated.getMethod(),
                                        mutated.getURI().getRawPath(),
                                        userId.isBlank() ? "anonymous" : userId,
                                        status != null ? status.value() : "N/A",
                                        elapsedMs);
                            });
                });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
