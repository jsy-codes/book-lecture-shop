package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.PerfData;
import com.jsy_codes.book_lecture_shop.support.QueryStats;
import com.jsy_codes.book_lecture_shop.support.QueryStats.Sample;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 단계 5 기준선: 개선 전 조회 화면의 SQL 문 수와 응답 시간을 잰다 (ADR-0004).
 * 기본 test에서 제외되며 {@code ./gradlew performanceTest --tests "*QueryPerformanceBaselineTest"}로 실행한다.
 * 측정용 데이터는 JDBC로 넣고 끝나면 지운다. 어떤 값도 단정하지 않고 숫자만 기록한다.
 */
@Tag("performance")
class QueryPerformanceBaselineTest extends IntegrationTestBase {

    static final int[] ORDER_SIZES = {10, 100, 1000};
    static final int ITEMS_PER_ORDER = 3;
    static final int POSTS = 300000;
    static final int RUNS = 5;

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired EntityManagerFactory emf;
    @Autowired DataSource dataSource;

    private record Row(String scenario, String detail, Sample sample) {
    }

    @Test
    @DisplayName("개선 전 기준선: /orders, /orders/new, /books의 SQL 문 수와 응답 시간")
    void baseline() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        PerfData data = new PerfData(jdbc);
        QueryStats stats = new QueryStats(emf);
        List<Row> rows = new ArrayList<>();
        StringBuilder explain = new StringBuilder();

        data.cleanup();
        try {
            List<Long> itemIds = data.createItems(100);

            // 1) 주문 목록: 주문 수가 늘 때 SQL 문 수가 어떻게 느는가
            for (int n : ORDER_SIZES) {
                String email = "perf-orders-" + n + "@test.local";
                Long userId = data.createUser(email);
                data.createOrders(userId, itemIds, n, ITEMS_PER_ORDER);
                data.analyze();
                CustomUserDetails login = (CustomUserDetails) userDetailsService.loadUserByUsername(email);
                rows.add(new Row("GET /orders", "주문 " + n + "건 (주문당 상품 " + ITEMS_PER_ORDER + "개)",
                        stats.measure(() -> request("/orders", login), RUNS)));
            }

            // 2) 상품 전체 조회(주문 폼의 드롭다운): 상품 수에 따라
            CustomUserDetails user1 = (CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com");
            Integer itemsNow = jdbc.queryForObject("select count(*) from item", Integer.class);
            rows.add(new Row("GET /orders/new", "상품 " + itemsNow + "개",
                    stats.measure(() -> request("/orders/new", user1), RUNS)));
            data.createItems(4900);
            itemsNow = jdbc.queryForObject("select count(*) from item", Integer.class);
            rows.add(new Row("GET /orders/new", "상품 " + itemsNow + "개",
                    stats.measure(() -> request("/orders/new", user1), RUNS)));

            // 3) 도서 게시글 목록: 앞쪽 페이지와 깊은 페이지, 카테고리 필터
            data.createBookPosts(POSTS, itemIds);
            data.analyze();
            Integer active = jdbc.queryForObject("select count(*) from post where deleted_at is null and title like 'PERF %'",
                    Integer.class);
            String postsDetail = "글 " + POSTS + "개 (삭제 제외 " + active + "개), 페이지 크기 10";
            rows.add(new Row("GET /books?page=0", postsDetail,
                    stats.measure(() -> request("/books?page=0", user1), RUNS)));
            rows.add(new Row("GET /books?page=15000", "깊은 페이지(offset 150000), " + postsDetail,
                    stats.measure(() -> request("/books?page=15000", user1), RUNS)));
            rows.add(new Row("GET /books?categoryType=SQLD&page=0", "카테고리 필터, " + postsDetail,
                    stats.measure(() -> request("/books?categoryType=SQLD&page=0", user1), RUNS)));
            rows.add(new Row("GET /books?categoryType=SQLD&page=7500", "카테고리 필터 + 깊은 페이지, " + postsDetail,
                    stats.measure(() -> request("/books?categoryType=SQLD&page=7500", user1), RUNS)));

            // 4) 실행 계획: 인덱스를 타는지, 정렬을 따로 하는지
            appendExplain(explain, jdbc, "도서 글 목록 (깊은 페이지)",
                    "explain select bp.id from book_post bp join post p on p.id = bp.id "
                            + "where p.deleted_at is null order by p.created_at desc limit 10 offset 150000");
            appendExplain(explain, jdbc, "도서 글 목록 + 카테고리",
                    "explain select bp.id from book_post bp join post p on p.id = bp.id "
                            + "where p.deleted_at is null and bp.category_type = 'SQLD' "
                            + "order by p.created_at desc limit 10 offset 75000");
            appendExplain(explain, jdbc, "내 주문 목록",
                    "explain select o.id from orders o join users u on u.user_id = o.user_user_id "
                            + "where u.email = 'perf-orders-1000@test.local'");
        } finally {
            data.cleanup();
        }

        String report = report(rows, explain.toString());
        System.out.println(report);
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build", "performance-report-baseline.txt"), report, StandardCharsets.UTF_8);
    }

    private int request(String url, CustomUserDetails login) throws Exception {
        return mockMvc.perform(get(url).with(user(login)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString().length();
    }

    private void appendExplain(StringBuilder sb, JdbcTemplate jdbc, String title, String sql) {
        sb.append(String.format("%n[EXPLAIN] %s%n", title));
        sb.append(String.format("%-8s %-12s %-10s %-22s %-9s %s%n", "table", "type", "key", "possible_keys", "rows", "Extra"));
        for (Map<String, Object> r : jdbc.queryForList(sql)) {
            sb.append(String.format("%-8s %-12s %-10s %-22s %-9s %s%n",
                    r.get("table"), r.get("type"), r.get("key"), r.get("possible_keys"), r.get("rows"), r.get("Extra")));
        }
    }

    private String report(List<Row> rows, String explain) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[조회 성능 기준선] 개선 전, 시간은 %d회 중앙값(예열 2회 제외), MockMvc로 템플릿 렌더링까지 포함%n", RUNS));
        sb.append(String.format("%-38s %-9s %-10s %-10s %s%n", "화면", "SQL 문", "ms", "응답(자)", "조건"));
        for (Row r : rows) {
            sb.append(String.format("%-38s %-9d %-10.1f %-10d %s%n",
                    r.scenario(), r.sample().statements(), r.sample().millis(), r.sample().bytes(), r.detail()));
        }
        sb.append(explain);
        return sb.toString();
    }
}
