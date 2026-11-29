package io.github.chunyoungsang.moviebot.infra.cgv;

import io.github.chunyoungsang.moviebot.domain.movie.crawler.MovieCrawler;
import io.github.chunyoungsang.moviebot.domain.movie.crawler.CrawlException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.RequestOptions;
import io.github.chunyoungsang.moviebot.domain.movie.dto.ScreeningResult;
import jakarta.annotation.PreDestroy;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Supplier;

/**
 * Playwright 기반 CGV 크롤러.
 * 헤드리스 Chromium → Cloudflare 자동 통과 → CGV 내부 API 호출.
 * 스레드마다 브라우저 세션을 따로 두어 여러 그룹을 동시에 크롤링할 수 있다 (crawlExecutor).
 */
@Slf4j
@Component
@Profile("!loadtest")   // 부하 테스트에서는 실제 CGV 대신 LoadTestMovieCrawler
public class CgvCrawler implements MovieCrawler {

    private static final String BASE    = "https://cgv.co.kr/api/v1/booking";
    private static final String CO_CD   = "A420";
    private static final DateTimeFormatter YMD  = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HHmm");

    // 극장명 → siteNo (Network 탭에서 확인된 값)
    static final Map<String, String> THEATER_SITE_NO = new LinkedHashMap<>(Map.of(
            "영등포", "0059",
            "영등포타임스퀘어", "0059",
            "용산", "0013",
            "용산아이파크몰", "0013",
            "강남", "0056",
            "홍대", "0212",
            "신촌", "0086",
            "왕십리", "0215",
            "건대입구", "0208",
            "여의도", "0219"
    ));

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 크롤링 스레드마다 자기 브라우저 세션을 가진다 (Playwright 는 만든 스레드에서만 사용 가능).
     * 처음 크롤링할 때 만들어지고, 크롤링 스레드풀의 스레드가 살아 있는 동안 재사용된다.
     */
    private final PerThreadResource<Session> sessions;
    private final MeterRegistry meterRegistry;

    @Autowired
    public CgvCrawler(MeterRegistry meterRegistry) {
        this(meterRegistry, Session::open);
    }

    /** 테스트에서 실제 브라우저 대신 가짜 세션을 넣기 위한 생성자 */
    CgvCrawler(MeterRegistry meterRegistry, Supplier<Session> sessionFactory) {
        this.meterRegistry = meterRegistry;
        this.sessions = new PerThreadResource<>(sessionFactory);
    }

    /**
     * 지표 crawl.errors{cinema, stage, reason}: 크롤링 중 실패 횟수.
     * 극장 일부만 실패해 결과는 돌려준 경우(부분 실패)도 여기에만 기록된다.
     * stage: browser / cloudflare / movie_search / schedule, reason: http_403, http_502, request_failed, bad_response ...
     */
    private void recordError(String stage, String reason) {
        meterRegistry.counter("crawl.errors", "cinema", getCinemaName(), "stage", stage, "reason", reason).increment();
    }

    /** 스레드 하나가 쓰는 Playwright + 브라우저 + 컨텍스트 + Cloudflare 인증 상태 */
    static final class Session implements AutoCloseable {
        private final Playwright playwright;
        private final Browser browser;
        private final BrowserContext context;
        private boolean cfReady = false;

        Session(Playwright playwright, Browser browser, BrowserContext context) {
            this.playwright = playwright;
            this.browser = browser;
            this.context = context;
        }

        static Session open() {
            Playwright playwright = Playwright.create();
            try {
                Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                        .setHeadless(true)
                        .setArgs(List.of("--no-sandbox", "--disable-setuid-sandbox",
                                "--disable-dev-shm-usage", "--disable-gpu")));
                BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                        .setUserAgent("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
                                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"));
                log.info("Playwright 브라우저 세션 생성 ({})", Thread.currentThread().getName());
                return new Session(playwright, browser, context);
            } catch (RuntimeException e) {
                playwright.close();
                throw e;
            }
        }

        @Override
        public void close() {
            try { context.close(); } catch (Exception ignored) {}
            try { browser.close(); } catch (Exception ignored) {}
            playwright.close();
        }
    }

    @PreDestroy
    public void cleanup() {
        sessions.closeAll();
    }

    @Override
    public String getCinemaName() { return "CGV"; }

    @Override
    public List<ScreeningResult> crawl(String movieTitle, LocalDate date) {
        return crawl(movieTitle, null, date);
    }

    @Override
    public List<ScreeningResult> crawl(String movieTitle, String siteHint, LocalDate date) {
        Session session;
        try {
            session = sessions.get();
        } catch (RuntimeException e) {
            recordError("browser", "browser");
            throw new CrawlException("browser", "Playwright 브라우저 세션 생성 실패: " + e.getMessage(), e);
        }
        try {
            ensureCfReady(session);

            Optional<String> movNo;
            try {
                movNo = findMovNo(session, movieTitle);
            } catch (CrawlException e) {
                recordError("movie_search", e.getReason());
                throw e;
            }
            if (movNo.isEmpty()) {
                log.warn("CGV: 영화를 찾을 수 없습니다 [{}]", movieTitle);
                return List.of();
            }

            List<String> siteNos = resolveSiteNos(siteHint);
            List<ScreeningResult> results = new ArrayList<>();
            CrawlException lastFailure = null;
            int failed = 0;

            for (String siteNo : siteNos) {
                try {
                    results.addAll(searchSchedules(session, movNo.get(), siteNo, date));
                } catch (CrawlException e) {
                    // 일부 극장 실패는 나머지 결과를 살린다
                    failed++;
                    lastFailure = e;
                    recordError("schedule", e.getReason());
                    log.warn("CGV 스케줄 조회 실패 (movNo={}, siteNo={}): {}", movNo.get(), siteNo, e.getMessage());
                }
            }
            if (lastFailure != null && failed == siteNos.size()) {
                throw new CrawlException(lastFailure.getReason(),
                        "CGV 스케줄 조회가 모든 극장(" + failed + "곳)에서 실패: " + lastFailure.getMessage(), lastFailure);
            }

            log.info("CGV: [{}] siteHint={} {} → {}건 (실패 극장 {}/{})",
                    movieTitle, siteHint, date, results.size(), failed, siteNos.size());
            return results;

        } catch (CrawlException e) {
            session.cfReady = false; // 다음 호출 시 CF 재인증
            throw e;
        } catch (RuntimeException e) {
            session.cfReady = false;
            recordError("unknown", "request_failed");
            throw new CrawlException("request_failed", "CGV 크롤링 실패: " + e.getMessage(), e);
        }
    }

    // ── CF 인증 ────────────────────────────────────────────────

    private void ensureCfReady(Session session) {
        if (session.cfReady) return;
        try {
            Page page = session.context.newPage();
            page.navigate("https://www.cgv.co.kr");
            page.waitForLoadState();
            page.close();
            session.cfReady = true;
            log.info("CGV Cloudflare 인증 완료");
        } catch (Exception e) {
            recordError("cloudflare", "request_failed");
            log.warn("CGV CF 인증 실패 (계속 시도): {}", e.getMessage());
        }
    }

    // ── 영화 검색 ──────────────────────────────────────────────

    /**
     * 영화 번호 찾기. 검색 결과에 없으면 empty, 검색 API 호출이 실패하면 CrawlException.
     * CGV 검색은 띄어쓰기에 민감하므로 입력 그대로 → 첫 단어 순으로 넓혀 검색하고,
     * 결과는 공백·문장부호를 뺀 제목끼리 비교한다.
     */
    private Optional<String> findMovNo(Session session, String movieTitle) {
        for (String keyword : searchKeywords(movieTitle)) {
            String url = BASE + "/searchAtktTopPostrList?coCd=" + CO_CD
                    + "&movNm=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                    + "&div=&attrCd=";

            JsonNode root = readJson(getJson(session, url), url);
            if (root.path("statusCode").asInt(-1) != 0) {
                log.warn("CGV 영화 검색 statusCode={} [{}]", root.path("statusCode").asString(), keyword);
                continue;
            }
            Optional<String> movNo = pickMovNo(root.path("data"), movieTitle);
            if (movNo.isPresent()) return movNo;
        }
        return Optional.empty();
    }

    /** 검색어 후보: 입력 그대로, 그다음 첫 단어 (공백이 없으면 앞 두 글자). 중복 제거 */
    static List<String> searchKeywords(String movieTitle) {
        String title = movieTitle.strip();
        String[] words = title.split("\\s+");
        String wider = words.length > 1 ? words[0] : title.substring(0, Math.min(2, title.length()));
        return wider.equals(title) ? List.of(title) : List.of(title, wider);
    }

    /** 검색 결과에서 고르기: 정규화한 제목이 같으면 우선, 없으면 입력을 포함하는 첫 영화 */
    static Optional<String> pickMovNo(JsonNode data, String movieTitle) {
        String wanted = normalizeTitle(movieTitle);
        if (wanted.isEmpty()) return Optional.empty();
        String partial = null;
        for (JsonNode movie : data) {
            String nm = normalizeTitle(movie.path("movNm").asString(""));
            if (nm.equals(wanted)) return Optional.of(movie.path("movNo").asString());
            if (partial == null && nm.contains(wanted)) partial = movie.path("movNo").asString();
        }
        return Optional.ofNullable(partial);
    }

    /** 글자·숫자만 남기고 소문자로 ("슬픈 연대" = "슬픈연대", "스파이더맨-브랜드 뉴 데이" = "스파이더맨브랜드뉴데이") */
    private static String normalizeTitle(String title) {
        return title.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(java.util.Locale.ROOT);
    }

    // ── 상영 스케줄 조회 ────────────────────────────────────────

    /** 극장 한 곳의 상영 스케줄. 상영이 없으면 빈 리스트, API 호출이 실패하면 CrawlException */
    private List<ScreeningResult> searchSchedules(Session session, String movNo, String siteNo, LocalDate date) {
        String url = BASE + "/searchSchByMov?coCd=" + CO_CD
                + "&siteNo=" + siteNo
                + "&scnYmd=" + date.format(YMD)
                + "&movNo=" + movNo
                + "&rtctlScopCd=08";

        JsonNode root = readJson(getJson(session, url), url);
        // statusCode 가 0 이 아닌 경우가 "상영 없음"인지 오류인지 확인할 수 없어 기존처럼 빈 결과로 둔다
        if (root.path("statusCode").asInt(-1) != 0) return List.of();

        List<ScreeningResult> results = new ArrayList<>();
        try {
            for (JsonNode item : root.path("data")) {
                results.add(toResult(item));
            }
        } catch (RuntimeException e) {
            throw new CrawlException("bad_response", "CGV 스케줄 응답 형식 오류 " + url + ": " + e.getMessage(), e);
        }
        return results;
    }

    private ScreeningResult toResult(JsonNode item) {
        String siteNm  = item.path("siteNm").asString();   // "CGV 영등포타임스퀘어"
        String scnsNm  = item.path("scnsNm").asString();   // "SCREENX관 (리클라이너)"
        String movNm   = item.path("movNm").asString();    // "스파이더맨-브랜드 뉴 데이"
        String scnYmd  = item.path("scnYmd").asString();   // "20260907"
        String startTm = item.path("scnsrtTm").asString(); // "0840"
        int    seats   = item.path("frSeatCnt").asInt(-1);
        String movNo   = item.path("movNo").asString();
        String siteNo  = item.path("siteNo").asString();

        LocalDate date = LocalDate.parse(scnYmd, YMD);
        LocalTime time = parseTime(startTm);

        // theater 필드에 극장명+관명 합침 → matches() 체크용
        String theater = siteNm + " " + scnsNm;
        String bookingUrl = "https://www.cgv.co.kr/reservation/?movNo=" + movNo + "&siteNo=" + siteNo;

        return new ScreeningResult("CGV", theater, movNm, date, time, seats, true, bookingUrl);
    }

    // ── HTTP ──────────────────────────────────────────────────

    /** 응답 본문. 2xx 가 아니거나 호출 자체가 실패하면 CrawlException */
    private String getJson(Session session, String url) {
        APIResponse response;
        try {
            response = session.context.request().get(url,
                    RequestOptions.create()
                            .setHeader("Accept", "application/json")
                            .setHeader("Referer", "https://www.cgv.co.kr/"));
        } catch (RuntimeException e) {
            session.cfReady = false;
            throw new CrawlException("request_failed", "CGV API 호출 실패 " + url + ": " + e.getMessage(), e);
        }
        if (!response.ok()) {
            // 403 은 대개 Cloudflare 차단
            throw new CrawlException("http_" + response.status(), "CGV API 오류 " + response.status() + ": " + url);
        }
        return response.text();
    }

    private JsonNode readJson(String body, String url) {
        try {
            return objectMapper.readTree(body);
        } catch (RuntimeException e) {
            throw new CrawlException("bad_response", "CGV 응답이 JSON 이 아님 " + url + ": " + e.getMessage(), e);
        }
    }

    // ── 유틸 ──────────────────────────────────────────────────

    private List<String> resolveSiteNos(String siteHint) {
        if (siteHint != null) {
            String found = THEATER_SITE_NO.entrySet().stream()
                    .filter(e -> siteHint.contains(e.getKey()) || e.getKey().contains(siteHint))
                    .map(Map.Entry::getValue)
                    .findFirst().orElse(null);
            if (found != null) return List.of(found);
            log.warn("CGV: 알 수 없는 극장 [{}] → 전체 조회", siteHint);
        }
        return new ArrayList<>(new LinkedHashSet<>(THEATER_SITE_NO.values()));
    }

    private LocalTime parseTime(String hhmm) {
        if (hhmm == null || hhmm.isBlank()) return null;
        try {
            String padded = hhmm.length() == 3 ? "0" + hhmm : hhmm;
            return LocalTime.parse(padded, HHMM);
        } catch (Exception e) { return null; }
    }
}