package com.indie.gateway.global.common.util;

import org.springframework.http.HttpMethod;

import java.util.List;

/** 경로 분류 - 공개 경로, CSRF 면제, 인증이 걸리는 경로를 한 곳에서 정의합니다 */
public final class PathRules {

    /**
     * 인증을 따지는 경로. 여기에 없는 경로는 토큰 검사 없이 라우팅 단계에서 404 가 됩니다 (/internal/** 등)
     * 56B, 57A - 관리자 경로(/api/studio, /api/admin-ai, /api/stage-jobs)는 KT 로 빠져 여기 없습니다
     */
    private static final List<String> KNOWN_PREFIXES = List.of(
            "/api/members", "/api/catalog", "/api/cart", "/api/concerts", "/api/payments",
            "/api/chatbot", "/api/recommender", "/api/auth");

    /**
     * 인증 검사 대상인 공개 API 경로인지 확인합니다.
     *
     * @param path 검사할 요청 경로
     */
    public static boolean isKnown(String path) {
        if (under(path, "/api/recommender/admin")) return false;   // 추천 관리자 API - 클러스터 안 전용, 라우트 없음 -> 404
        return KNOWN_PREFIXES.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/"));
    }

    /**
     * 토큰 없이 통과 (§5-2) - 토큰이 있으면 검증해서 클레임을 붙이고, 깨진 토큰은 익명으로 취급
     *
     * @param method HTTP 메서드
     * @param path 검사할 요청 경로
     */
    public static boolean isPublic(HttpMethod method, String path) {
        if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method)) {
            if (under(path, "/api/catalog") || under(path, "/api/concerts")
                    || under(path, "/actuator/health") || under(path, "/fallback")
                    || path.equals("/api/auth/signup")                 // 가입 화면 진입 확인 (SIGNUP 쿠키)
                    || under(path, "/api/members/terms")) {            // 가입 약관 동의 (M24), 푸터 약관 화면 (M25 /{code})
                return true;
            }
            // 추천 공개 경로 - ai-service docs/recommender-api.md 인증 열 그대로 (시맨틱 검색, 개인 추천 /{tab}, 피드백은 로그인)
            if (path.equals("/api/recommender/status") || path.startsWith("/api/recommender/popular/")
                    || path.startsWith("/api/recommender/similar/") || path.equals("/api/recommender/onboarding/similar")) {
                return true;
            }
        }
        if (HttpMethod.POST.equals(method) && path.startsWith("/api/payments/webhook/")) return true;
        // 만료된 AT 로도 호출돼야 하는 Gateway 자체 엔드포인트 (선제 갱신 실패 시 폴백, 로그아웃), AT 가 아직 없는 가입 완료 (SIGNUP 쿠키)
        if (HttpMethod.POST.equals(method) && (path.equals("/api/auth/refresh") || path.equals("/api/auth/logout")
                || path.equals("/api/auth/signup"))) {
            return true;
        }
        return isOAuth(path);
    }

    /**
     * OAuth 경로인지 확인합니다.
     *
     * @param path 검사할 요청 경로
     */
    public static boolean isOAuth(String path) {
        return path.startsWith("/oauth2/");   // 시작 /oauth2/authorization/*, 콜백 /oauth2/code/*
    }

    /**
     * 서명 요청 경로인지 확인합니다.
     *
     * @param path 검사할 요청 경로
     */
    public static boolean isIngest(String path) {
        return path.startsWith("/ingest/");
    }

    /**
     * CSRF 면제 (§5-5) - 웹훅은 PG 서버라 쿠키가 없고, OAuth 는 state 가 대신합니다. 수집은 서명이 대신합니다
     *
     * @param path 검사할 요청 경로
     */
    public static boolean isCsrfExempt(String path) {
        return path.startsWith("/api/payments/webhook/") || isOAuth(path) || isIngest(path);
    }

    /**
     * 상태를 변경하는 HTTP 메서드인지 확인합니다.
     *
     * @param method HTTP 메서드
     */
    public static boolean isStateChanging(HttpMethod method) {
        return HttpMethod.POST.equals(method) || HttpMethod.PUT.equals(method)
                || HttpMethod.PATCH.equals(method) || HttpMethod.DELETE.equals(method);
    }

    private static boolean under(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private PathRules() {}
}
