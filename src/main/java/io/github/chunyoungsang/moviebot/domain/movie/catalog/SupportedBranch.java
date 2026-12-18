package io.github.chunyoungsang.moviebot.domain.movie.catalog;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 알림을 신청할 수 있는 CGV 지점과 CGV siteNo.
 *
 * 크롤러는 여기 있는 지점만 조회할 수 있다. 목록에 없는 지점을 받으면 신청은 되지만 알림이 영영 오지 않으므로
 * 신청 단계에서 이 목록으로 거른다. 이름 일부만 겹쳐도 같은 지점으로 보면("강남○○" → 강남) 다른 지점을 조회하므로
 * 대표 이름과 별칭이 정확히 같을 때만 인정한다.
 *
 * 대표 이름은 CGV 응답의 극장명(siteNm, 예: "CGV 영등포타임스퀘어")에 들어 있어야 한다. 매칭이 포함 여부로 판단하기 때문.
 */
public enum SupportedBranch {

    YEONGDEUNGPO("영등포", "0059", "영등포타임스퀘어", "타임스퀘어"),
    YONGSAN("용산", "0013", "용산아이파크몰", "아이파크몰"),
    GANGNAM("강남", "0056"),
    HONGDAE("홍대", "0212", "홍대입구"),
    SINCHON("신촌", "0086", "신촌아트레온"),
    WANGSIMNI("왕십리", "0215"),
    KONDAE("건대입구", "0208", "건대"),
    YEOUIDO("여의도", "0219");

    private final String displayName;
    private final String siteNo;
    private final List<String> aliases;

    SupportedBranch(String displayName, String siteNo, String... aliases) {
        this.displayName = displayName;
        this.siteNo = siteNo;
        this.aliases = List.of(aliases);
    }

    public String displayName() { return displayName; }
    public String siteNo() { return siteNo; }

    /** 대표 이름 또는 별칭과 정확히 같은 지점 (앞뒤·중간 공백, "CGV" 접두어 무시). 없으면 empty */
    public static Optional<SupportedBranch> find(String input) {
        if (input == null) return Optional.empty();
        String key = normalize(input);
        if (key.isEmpty()) return Optional.empty();
        return Arrays.stream(values())
                .filter(b -> Stream.concat(Stream.of(b.displayName), b.aliases.stream())
                        .anyMatch(name -> normalize(name).equals(key)))
                .findFirst();
    }

    /** 안내 문구용: "영등포, 용산, 강남, ..." */
    public static String displayNames() {
        return Arrays.stream(values()).map(SupportedBranch::displayName).collect(Collectors.joining(", "));
    }

    private static String normalize(String text) {
        String key = text.replaceAll("\\s+", "").toUpperCase();
        return key.startsWith("CGV") ? key.substring(3) : key;
    }
}
