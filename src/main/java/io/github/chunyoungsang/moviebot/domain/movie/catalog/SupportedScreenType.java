package io.github.chunyoungsang.moviebot.domain.movie.catalog;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 알림을 신청할 수 있는 관 종류.
 *
 * 매칭은 CGV 상영관 이름(scnsNm, 예: "IMAX관", "1관 THX")에 관 이름이 들어 있는지로 판단한다.
 * "아이맥스"처럼 표기가 다르면 매칭되지 않아 알림이 오지 않으므로, 신청 단계에서 정해진 이름으로 바꾸고
 * 목록에 없는 관은 거른다. 대표 이름은 CGV 상영관 이름에 그대로 들어 있는 표기여야 한다.
 */
public enum SupportedScreenType {

    IMAX("IMAX", "아이맥스"),
    FOUR_DX("4DX", "포디엑스"),
    SCREEN_X("ScreenX", "스크린X", "스크린엑스"),
    THX("THX", "티에이치엑스"),
    SUITE("SUITE", "스위트", "스위트시네마", "SUITECINEMA");

    private final String displayName;
    private final List<String> aliases;

    SupportedScreenType(String displayName, String... aliases) {
        this.displayName = displayName;
        this.aliases = List.of(aliases);
    }

    public String displayName() { return displayName; }

    /** 대표 이름 또는 별칭과 정확히 같은 관 (대소문자·공백, 끝의 "관" 무시). 없으면 empty */
    public static Optional<SupportedScreenType> find(String input) {
        if (input == null) return Optional.empty();
        String key = normalize(input);
        if (key.isEmpty()) return Optional.empty();
        return Arrays.stream(values())
                .filter(t -> Stream.concat(Stream.of(t.displayName), t.aliases.stream())
                        .anyMatch(name -> normalize(name).equals(key)))
                .findFirst();
    }

    /** 안내 문구용: "IMAX, 4DX, ScreenX, THX, SUITE" */
    public static String displayNames() {
        return Arrays.stream(values()).map(SupportedScreenType::displayName).collect(Collectors.joining(", "));
    }

    private static String normalize(String text) {
        String key = text.replaceAll("\\s+", "").toUpperCase();
        return key.endsWith("관") ? key.substring(0, key.length() - 1) : key;
    }
}
