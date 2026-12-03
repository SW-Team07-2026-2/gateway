package com.indie.gateway.global.filter;

import com.indie.gateway.domain.auth.entity.TokenClaims;
import com.indie.gateway.domain.auth.client.MemberAuthClient;
import com.indie.gateway.global.common.exception.CommonErrorCode;
import com.indie.gateway.domain.auth.exception.AuthErrorCode;
import com.indie.gateway.global.common.response.ErrorResponses;
import com.indie.gateway.global.common.util.GatewayAttributes;
import com.indie.gateway.global.common.util.PathRules;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 인증용 Redis 에서 로그아웃한 토큰(member:blacklist:{jti})과 탈퇴한 회원(member:withdrawn:{userId})을 한 번에(MGET) 확인합니다.
 * 두 키는 Member가 씁니다. 표시가 없으면 회원 DB로 확인하고 Redis 장애 시 보호 요청을 차단합니다.
 * 회원 DB 확인은 "있음" 결과만 10초 기억합니다 - 요청마다 Member 를 부르지 않게. 탈퇴 표시는 매 요청 먼저 보므로 바로 막히고,
 * 표시를 잃었을 때만 최대 10초 늦게 막힙니다. "없음", 오류는 기억하지 않습니다.
 * 공개 경로(GET 공연, 순번 조회 등)는 Redis 표시만 보고 회원 DB 확인은 하지 않습니다 - 티켓 오픈 때 요청 대부분이라 Member 호출이 몰리지 않게.
 * Redis 확인 실패는 공개 경로도 503 - 익명으로 넘기면 로그인이 필요한 GET(순번 조회, 좌석)이 서비스에서 401 이 됩니다.
 */
@Component
public class BlacklistFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(BlacklistFilter.class);
    private static final Duration TIMEOUT = Duration.ofMillis(500);   // 부하로 CPU 가 꽉 차면 100ms 는 Redis 가 한가해도 넘김 (AWS S4 503)
    private static final long EXISTS_TTL_MS = 10_000;
    private static final int EXISTS_MAX = 100_000;   // 넘으면 만료된 것부터 정리, 그래도 넘으면 기억하지 않음 (메모리 상한)

    private final ReactiveStringRedisTemplate authRedis;
    private final MeterRegistry meterRegistry;
    private final MemberAuthClient member;
    private final Map<String, Long> existsUntil = new ConcurrentHashMap<>();   // 회원 번호 -> 기억 만료 시각(ms)

    public BlacklistFilter(@Qualifier("authRedis") ReactiveStringRedisTemplate authRedis, MeterRegistry meterRegistry, MemberAuthClient member) {
        this.authRedis = authRedis;
        this.meterRegistry = meterRegistry;
        this.member = member;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        TokenClaims claims = GatewayAttributes.claims(exchange);
        if (claims == null) {
            return chain.filter(exchange);
        }
        boolean publicPath = PathRules.isPublic(exchange.getRequest().getMethod(), exchange.getRequest().getPath().value());
        return authRedis.opsForValue().multiGet(List.of("member:blacklist:" + claims.jti(), "member:withdrawn:" + claims.sub()))
                .map(values -> present(values, 0) ? "revoked" : present(values, 1) ? "withdrawn" : "")
                .timeout(TIMEOUT)
                .onErrorResume(e -> {
                    log.error("blacklist_check_failed error={}", e.toString());
                    meterRegistry.counter("gateway.blacklist.failure").increment();
                    return Mono.just("unavailable");
                })
                .flatMap(reason -> reason.isEmpty() && !publicPath ? memberCheck(claims.sub()) : Mono.just(reason))
                .flatMap(reason -> {
                    if (reason.isEmpty()) return chain.filter(exchange);
                    meterRegistry.counter("gateway.auth.failure", "reason", reason).increment();
                    exchange.getAttributes().remove(GatewayAttributes.CLAIMS);
                    boolean unavailable = reason.equals("unavailable");
                    if (publicPath && !unavailable) {
                        return chain.filter(exchange);   // 로그아웃, 탈퇴한 토큰은 공개 경로를 익명으로 계속
                    }
                    return ErrorResponses.write(exchange, unavailable
                            ? CommonErrorCode.SERVICE_UNAVAILABLE : AuthErrorCode.TOKEN_REVOKED);
                });
    }

    /**
     * 회원 DB 확인 - 10초 안에 "있음"을 본 회원이면 부르지 않음
     *
     * @param userId 토큰의 회원 번호 (sub)
     * @return "" 있음, "withdrawn" 없음, "unavailable" Member 오류 또는 2초 초과
     */
    private Mono<String> memberCheck(String userId) {
        Long until = existsUntil.get(userId);
        if (until != null && until > System.currentTimeMillis()) {
            return Mono.just("");
        }
        return member.exists(userId).timeout(Duration.ofSeconds(2))
                .map(exists -> {
                    if (!exists) {
                        existsUntil.remove(userId);
                        return "withdrawn";
                    }
                    remember(userId);
                    return "";
                })
                .defaultIfEmpty("unavailable")
                .onErrorReturn("unavailable");
    }

    private void remember(String userId) {
        long now = System.currentTimeMillis();
        if (existsUntil.size() >= EXISTS_MAX) {
            existsUntil.values().removeIf(t -> t <= now);
        }
        if (existsUntil.size() < EXISTS_MAX) {
            existsUntil.put(userId, now + EXISTS_TTL_MS);
        }
    }

    /** MGET 은 없는 키를 null 이나 빈 값으로 돌려줍니다. Member 는 "1" 을 씁니다 */
    private static boolean present(List<String> values, int index) {
        String value = index < values.size() ? values.get(index) : null;
        return value != null && !value.isEmpty();
    }

    @Override
    public int getOrder() {
        return GatewayFilterOrder.BLACKLIST;
    }
}
