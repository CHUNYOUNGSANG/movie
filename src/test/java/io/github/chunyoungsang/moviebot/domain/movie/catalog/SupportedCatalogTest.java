package io.github.chunyoungsang.moviebot.domain.movie.catalog;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("지원 지점 · 관 종류")
class SupportedCatalogTest {

    @Test
    @DisplayName("지점: 대표 이름 · 별칭 · 공백 · CGV 접두어는 같은 지점으로, 대표 이름으로 바꾼다")
    void branchAliases() {
        assertThat(SupportedBranch.find("영등포")).contains(SupportedBranch.YEONGDEUNGPO);
        assertThat(SupportedBranch.find(" 영등포 타임스퀘어 ")).contains(SupportedBranch.YEONGDEUNGPO);
        assertThat(SupportedBranch.find("CGV 용산아이파크몰").map(SupportedBranch::displayName)).contains("용산");
        assertThat(SupportedBranch.find("건대").map(SupportedBranch::siteNo)).contains("0208");
    }

    @Test
    @DisplayName("지점: 목록에 없거나 이름 일부만 겹치면 지원하지 않는다 (다른 지점을 조회하지 않게)")
    void branchRejectsUnknownAndPartial() {
        assertThat(SupportedBranch.find("판교")).isEmpty();
        assertThat(SupportedBranch.find("강남구청")).isEmpty();
        assertThat(SupportedBranch.find("영")).isEmpty();
        assertThat(SupportedBranch.find(" ")).isEmpty();
        assertThat(SupportedBranch.find(null)).isEmpty();
    }

    @Test
    @DisplayName("관: 대소문자 · 한글 표기 · 끝의 '관'은 같은 관으로, CGV 상영관 이름 표기로 바꾼다")
    void screenTypeAliases() {
        assertThat(SupportedScreenType.find("imax").map(SupportedScreenType::displayName)).contains("IMAX");
        assertThat(SupportedScreenType.find("아이맥스").map(SupportedScreenType::displayName)).contains("IMAX");
        assertThat(SupportedScreenType.find("스크린X").map(SupportedScreenType::displayName)).contains("ScreenX");
        assertThat(SupportedScreenType.find("4DX관").map(SupportedScreenType::displayName)).contains("4DX");
        assertThat(SupportedScreenType.find("thx").map(SupportedScreenType::displayName)).contains("THX");
    }

    @Test
    @DisplayName("관: 목록에 없으면 지원하지 않는다")
    void screenTypeRejectsUnknown() {
        assertThat(SupportedScreenType.find("돌비")).isEmpty();
        assertThat(SupportedScreenType.find("IMA")).isEmpty();
        assertThat(SupportedScreenType.find(null)).isEmpty();
    }
}
