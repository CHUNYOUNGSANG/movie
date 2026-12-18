package io.github.chunyoungsang.moviebot.domain.movie.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("상영관 텍스트 → 관 타입")
class ScreenTypeTest {

    @Test
    @DisplayName("CGV 상영관 이름에서 관 타입을 찾고, 없으면 일반")
    void extractFrom() {
        assertThat(ScreenType.extractFrom("CGV 용산아이파크몰 IMAX관")).isEqualTo("IMAX");
        assertThat(ScreenType.extractFrom("CGV 영등포타임스퀘어 SCREENX관 (리클라이너)")).isEqualTo("ScreenX");
        assertThat(ScreenType.extractFrom("CGV 영등포타임스퀘어 1관 THX")).isEqualTo("THX");
        assertThat(ScreenType.extractFrom("CGV 강남 4DX관")).isEqualTo("4DX");
        assertThat(ScreenType.extractFrom("CGV 강남 3관")).isEqualTo("일반");
    }
}
