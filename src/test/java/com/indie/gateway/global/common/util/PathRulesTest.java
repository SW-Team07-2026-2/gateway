package com.indie.gateway.global.common.util;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** - 어시스턴트 -> 챗봇 경로 변경 (v49), 관리자 경로는 KT 로 (56B, 57A) */
class PathRulesTest {

    @Test
    void chatbotIsProtected() {
        assertThat(PathRules.isKnown("/api/chatbot/chat")).isTrue();
        assertThat(PathRules.isPublic(HttpMethod.POST, "/api/chatbot/chat")).isFalse();
    }

    /** 장바구니는 Catalog 로 가지만 /api/catalog 와 달리 조회도 로그인이 필요합니다 */
    @Test
    void cartIsProtected() {
        assertThat(PathRules.isKnown("/api/cart")).isTrue();
        assertThat(PathRules.isKnown("/api/cart/items/7")).isTrue();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/cart")).isFalse();
        assertThat(PathRules.isPublic(HttpMethod.POST, "/api/cart/items")).isFalse();
        assertThat(PathRules.isKnown("/api/cartoon")).isFalse();
    }

    /** 옛 경로와 /api/ai/** 는 인증 단계를 건너 라우팅에서 404 */
    @Test
    void oldAndInternalAiPathsAreUnknown() {
        assertThat(PathRules.isKnown("/api/assistant/chat")).isFalse();
        assertThat(PathRules.isKnown("/api/ai/documents")).isFalse();
    }

    /** 관리자, GPU 경로는 Gateway 에 없음 - 토큰이 있어도 404 (공개 라우트였던 stage-jobs 포함) */
    @Test
    void adminPathsAreUnknown() {
        assertThat(PathRules.isKnown("/api/studio/venues")).isFalse();
        assertThat(PathRules.isKnown("/api/admin-ai/chat")).isFalse();
        assertThat(PathRules.isKnown("/api/stage-jobs/next")).isFalse();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/stage-jobs/next")).isFalse();
    }

    /** 추천 - ai-service docs/recommender-api.md 인증 열 그대로. 공개는 status, 인기, 비슷한 아이템, 온보딩 */
    @Test
    void recommenderPublicPathsFollowServiceDocs() {
        assertThat(PathRules.isKnown("/api/recommender/artists")).isTrue();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/status")).isTrue();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/popular/artists")).isTrue();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/similar/ARTIST/7")).isTrue();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/onboarding/similar")).isTrue();
    }

    /** 개인 추천 /{tab}, 피드백, 시맨틱 검색은 로그인 */
    @Test
    void recommenderPersonalPathsAreProtected() {
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/artists")).isFalse();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/popular")).isFalse();   // /{tab} 의 tab=popular
        assertThat(PathRules.isPublic(HttpMethod.POST, "/api/recommender/feedback")).isFalse();
        assertThat(PathRules.isPublic(HttpMethod.POST, "/api/recommender/semantic-search")).isFalse();
    }

    /** 추천 관리자 API 는 클러스터 안 전용 - 토큰이 있어도 404 */
    @Test
    void recommenderAdminIsUnknown() {
        assertThat(PathRules.isKnown("/api/recommender/admin")).isFalse();
        assertThat(PathRules.isKnown("/api/recommender/admin/sync")).isFalse();
        assertThat(PathRules.isPublic(HttpMethod.GET, "/api/recommender/admin/status")).isFalse();
        assertThat(PathRules.isKnown("/api/recommender/administrator")).isTrue();   // 접두어만 같은 경로는 일반 추천 경로
    }
}
