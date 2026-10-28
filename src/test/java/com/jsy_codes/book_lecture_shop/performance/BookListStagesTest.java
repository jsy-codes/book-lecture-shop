package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.domain.post.BookPost;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.BookPostCursor;
import com.jsy_codes.book_lecture_shop.repository.BookPostListRow;
import com.jsy_codes.book_lecture_shop.repository.BookPostQueryRepository;
import com.jsy_codes.book_lecture_shop.repository.BookPostRepository;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.PerfData;
import com.jsy_codes.book_lecture_shop.support.QueryStats;
import com.jsy_codes.book_lecture_shop.support.SqlCapture;
import com.jsy_codes.book_lecture_shop.support.QueryStats.Sample;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 5 도서 글 목록 개선 측정 (ADR-0004). 글 30만 개에서
 * "현재(offset + 책 지연 로딩) -> offset + 책 fetch join -> offset + DTO -> keyset + DTO"를
 * 인덱스가 없을 때와 있을 때 모두 같은 방식으로 잰다. 인덱스는 테스트가 직접 지웠다가 다시 만든다(끝나면 원래대로).
 * {@code ./gradlew performanceTest --tests "*BookListStagesTest"}
 */
@Tag("performance")
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.jsy_codes.book_lecture_shop.support.SqlCapture")
class BookListStagesTest extends IntegrationTestBase {

    static final int POSTS = 300000;
    static final int PAGE = 10;
    static final int RUNS = 5;
    static final String INDEX = "idx_post_deleted_at_created_at";

    /** 어느 위치의 페이지인가: offset 행 건너뛴 곳. category가 null이면 전체 */
    private record Case(String label, CategoryType category, int offset) {
    }

    private record Row(String index, String label, String method, Sample sample) {
    }

    @Autowired EntityManagerFactory emf;
    @Autowired EntityManager em;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager txManager;
    @Autowired BookPostRepository bookPostRepository;
    @Autowired BookPostQueryRepository queryRepository;

    @Test
    @DisplayName("도서 글 목록: 인덱스 유무 x (offset 지연 로딩, offset fetch join, offset DTO, keyset DTO)")
    void stages() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        PerfData data = new PerfData(jdbc);
        QueryStats stats = new QueryStats(emf);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setReadOnly(true);
        List<Row> rows = new ArrayList<>();
        StringBuilder explain = new StringBuilder();

        List<Case> cases = List.of(
                new Case("첫 페이지", null, 0),
                new Case("깊은 페이지(offset 150,000)", null, 150000),
                new Case("SQLD 첫 페이지", CategoryType.SQLD, 0),
                new Case("SQLD 깊은 페이지(offset 75,000)", CategoryType.SQLD, 75000));

        data.cleanup();
        try {
            List<Long> itemIds = data.createItems(100);
            data.createBookPosts(POSTS, itemIds);

            // 각 위치의 keyset 커서: 그 위치 바로 앞 글의 (작성 시각, id)
            List<BookPostCursor> cursors = new ArrayList<>();
            for (Case c : cases) {
                cursors.add(c.offset() == 0 ? null : cursorBefore(jdbc, c.category(), c.offset()));
            }

            for (String indexState : new String[]{"없음", "있음"}) {
                if (indexState.equals("없음")) {
                    dropIndexIfExists(jdbc);
                } else {
                    createIndexIfMissing(jdbc);
                }
                data.analyze();

                for (int i = 0; i < cases.size(); i++) {
                    Case c = cases.get(i);
                    BookPostCursor cursor = cursors.get(i);
                    int pageNumber = c.offset() / PAGE;

                    rows.add(new Row(indexState, c.label(), "1 offset + 책 지연 로딩(현재)", stats.measure(inTx(tx, () -> {
                        Page<BookPost> page = c.category() == null
                                ? bookPostRepository.findActiveBookPosts(PageRequest.of(pageNumber, PAGE))
                                : bookPostRepository.findActiveBookPostsByCategoryType(c.category(), PageRequest.of(pageNumber, PAGE));
                        long sink = 0;
                        for (BookPost bp : page.getContent()) {
                            sink += bp.getBook().getPrice() + bp.getBook().getStockQuantity();
                        }
                        return page.getContent().size() + (int) (sink & 0);
                    }), RUNS)));

                    rows.add(new Row(indexState, c.label(), "2 offset + 책 fetch join", stats.measure(inTx(tx,
                            () -> fetchJoinPage(c.category(), c.offset())), RUNS)));

                    rows.add(new Row(indexState, c.label(), "3 offset + DTO", stats.measure(inTx(tx,
                            () -> queryRepository.searchByPage(c.category(), PageRequest.of(pageNumber, PAGE)).getContent().size()), RUNS)));

                    rows.add(new Row(indexState, c.label(), "4 keyset + DTO", stats.measure(inTx(tx,
                            () -> queryRepository.searchAfter(c.category(), cursor, PAGE).rows().size()), RUNS)));

                    // 직접 SQL: ORDER BY를 post 테이블의 컬럼(created_at, id)만으로 구성한 쿼리. Hibernate 통계 밖이라 SQL 문 수는 0으로 나온다(실제 1)
                    rows.add(new Row(indexState, c.label(), "5 keyset + 직접 SQL(post.id 정렬)", stats.measure(
                            () -> nativeKeyset(jdbc, c.category(), cursor), RUNS)));
                }

                BookPostCursor deep = cursors.get(1);
                Timestamp deepTs = Timestamp.valueOf(deep.createdAt());
                // Hibernate가 실제로 보낸 SQL과 그 실행 계획 (위 단순화한 EXPLAIN과 비교하려고)
                explainReal(explain, jdbc, tx, "인덱스 " + indexState + " / keyset 첫 페이지",
                        () -> queryRepository.searchAfter(null, null, PAGE), List.of(11));
                explainReal(explain, jdbc, tx, "인덱스 " + indexState + " / keyset 깊은 페이지",
                        () -> queryRepository.searchAfter(null, deep, PAGE), List.of(deepTs, deepTs, deepTs, deep.id(), 11));
                explainReal(explain, jdbc, tx, "인덱스 " + indexState + " / offset 깊은 페이지(목록+개수)",
                        () -> queryRepository.searchByPage(null, PageRequest.of(15000, PAGE)), List.of(150000, 10));
                appendExplain(explain, jdbc, "인덱스 " + indexState + " / offset 150,000",
                        "explain select bp.id from book_post bp join post p on p.id = bp.id "
                                + "where p.deleted_at is null order by p.created_at desc, p.id desc limit 10 offset 150000");
                appendExplain(explain, jdbc, "인덱스 " + indexState + " / keyset (offset 150,000 위치의 커서)",
                        "explain select bp.id from book_post bp join post p on p.id = bp.id "
                                + "where p.deleted_at is null and p.created_at <= '" + Timestamp.valueOf(deep.createdAt()) + "' "
                                + "and (p.created_at < '" + Timestamp.valueOf(deep.createdAt()) + "' or (p.created_at = '"
                                + Timestamp.valueOf(deep.createdAt()) + "' and p.id < " + deep.id() + ")) "
                                + "order by p.created_at desc, p.id desc limit 11");
            }

            verifySameRows(tx, cases, cursors);
        } finally {
            createIndexIfMissing(jdbc);
            data.cleanup();
        }

        String report = report(rows, explain.toString());
        System.out.println(report);
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build", "performance-report-books.txt"), report, StandardCharsets.UTF_8);
    }

    // 책을 목록과 함께 읽는 JPQL. 개수 쿼리는 따로 나간다.
    private int fetchJoinPage(CategoryType category, int offset) {
        String where = "bp.deletedAt is null" + (category != null ? " and bp.categoryType = :c" : "");
        var query = em.createQuery("select bp from BookPost bp join fetch bp.book where " + where
                + " order by bp.createdAt desc, bp.id desc", BookPost.class)
                .setFirstResult(offset).setMaxResults(PAGE);
        var count = em.createQuery("select count(bp) from BookPost bp where " + where, Long.class);
        if (category != null) {
            query.setParameter("c", category);
            count.setParameter("c", category);
        }
        List<BookPost> list = query.getResultList();
        count.getSingleResult();
        long sink = 0;
        for (BookPost bp : list) {
            sink += bp.getBook().getPrice();
        }
        return list.size() + (int) (sink & 0);
    }

    private SqlAndArgs nativeKeysetSql(CategoryType category, BookPostCursor cursor) {
        StringBuilder sql = new StringBuilder("select bp.id, p.title, p.content, bp.book_image_url, i.price, i.stock_quantity, p.created_at "
                + "from post p join book_post bp on bp.id = p.id join item i on i.item_id = bp.book_item_id "
                + "where p.deleted_at is null");
        List<Object> args = new ArrayList<>();
        if (category != null) {
            sql.append(" and bp.category_type = ?");
            args.add(category.name());
        }
        if (cursor != null) {
            Timestamp ts = Timestamp.valueOf(cursor.createdAt());
            sql.append(" and p.created_at <= ? and (p.created_at < ? or (p.created_at = ? and p.id < ?))");
            args.add(ts);
            args.add(ts);
            args.add(ts);
            args.add(cursor.id());
        }
        sql.append(" order by p.created_at desc, p.id desc limit 11");
        return new SqlAndArgs(sql.toString(), args.toArray());
    }

    private record SqlAndArgs(String sql, Object[] args) {
    }

    private int nativeKeyset(JdbcTemplate jdbc, CategoryType category, BookPostCursor cursor) {
        SqlAndArgs q = nativeKeysetSql(category, cursor);
        return Math.min(jdbc.queryForList(q.sql(), q.args()).size(), PAGE);
    }

    private List<Long> nativeKeysetIds(JdbcTemplate jdbc, CategoryType category, BookPostCursor cursor) {
        SqlAndArgs q = nativeKeysetSql(category, cursor);
        return jdbc.queryForList(q.sql(), q.args()).stream().limit(PAGE)
                .map(r -> ((Number) r.get("id")).longValue()).toList();
    }

    /** action이 보낸 SELECT 문장을 그대로 출력하고, 바인딩 값을 채워 EXPLAIN한다. 값 개수가 맞지 않으면 문장만 출력한다. */
    private void explainReal(StringBuilder sb, JdbcTemplate jdbc, TransactionTemplate tx, String title,
                             Runnable action, List<Object> params) {
        SqlCapture.start();
        tx.executeWithoutResult(status -> action.run());
        List<String> sqls = SqlCapture.stop();
        sb.append(String.format("%n[REAL SQL] %s%n", title));
        for (String sql : sqls) {
            if (!sql.trim().toLowerCase().startsWith("select")) {
                continue;
            }
            String oneLine = sql.replaceAll("\\s+", " ").trim();
            sb.append("  ").append(oneLine).append(System.lineSeparator());
            long marks = oneLine.chars().filter(ch -> ch == '?').count();
            String literal = oneLine;
            if (marks == params.size()) {
                for (Object p : params) {
                    String v = p instanceof Timestamp ? "'" + p + "'" : String.valueOf(p);
                    literal = literal.replaceFirst("\\?", java.util.regex.Matcher.quoteReplacement(v));
                }
            } else if (marks != 0) {
                sb.append("  (바인딩 값 개수가 달라 EXPLAIN 생략)").append(System.lineSeparator());
                continue;
            }
            sb.append(String.format("  %-6s %-10s %-34s %-9s %s%n", "table", "type", "key", "rows", "Extra"));
            for (Map<String, Object> r : jdbc.queryForList("explain " + literal)) {
                sb.append(String.format("  %-6s %-10s %-34s %-9s %s%n",
                        r.get("table"), r.get("type"), r.get("key"), r.get("rows"), r.get("Extra")));
            }
        }
    }

    private BookPostCursor cursorBefore(JdbcTemplate jdbc, CategoryType category, int offset) {
        String cond = category == null ? "" : " and bp.category_type = '" + category.name() + "'";
        return jdbc.queryForObject("select p.id, p.created_at from post p join book_post bp on bp.id = p.id "
                        + "where p.deleted_at is null" + cond + " order by p.created_at desc, p.id desc limit 1 offset " + (offset - 1),
                (rs, n) -> new BookPostCursor(rs.getTimestamp("created_at").toLocalDateTime(), rs.getLong("id")));
    }

    /** 세 방식이 같은 글을 같은 순서로 돌려주는지 확인한다 (정렬 기준과 커서 조건이 맞는지). */
    private void verifySameRows(TransactionTemplate tx, List<Case> cases, List<BookPostCursor> cursors) {
        for (int i = 0; i < cases.size(); i++) {
            Case c = cases.get(i);
            BookPostCursor cursor = cursors.get(i);
            int pageNumber = c.offset() / PAGE;
            tx.executeWithoutResult(status -> {
                Page<BookPost> page = c.category() == null
                        ? bookPostRepository.findActiveBookPosts(PageRequest.of(pageNumber, PAGE))
                        : bookPostRepository.findActiveBookPostsByCategoryType(c.category(), PageRequest.of(pageNumber, PAGE));
                List<Long> entityIds = page.getContent().stream().map(BookPost::getId).toList();
                List<Long> dtoIds = queryRepository.searchByPage(c.category(), PageRequest.of(pageNumber, PAGE))
                        .getContent().stream().map(BookPostListRow::id).toList();
                List<Long> keysetIds = queryRepository.searchAfter(c.category(), cursor, PAGE)
                        .rows().stream().map(BookPostListRow::id).toList();
                assertThat(entityIds).as(c.label() + " 엔티티 vs offset DTO").isEqualTo(dtoIds).hasSize(PAGE);
                assertThat(keysetIds).as(c.label() + " offset vs keyset").isEqualTo(dtoIds);
                assertThat(nativeKeysetIds(new JdbcTemplate(dataSource), c.category(), cursor)).as(c.label() + " keyset vs 직접 SQL").isEqualTo(dtoIds);
            });
        }
    }

    private void dropIndexIfExists(JdbcTemplate jdbc) {
        if (indexExists(jdbc)) {
            jdbc.execute("alter table post drop index " + INDEX);
        }
    }

    private void createIndexIfMissing(JdbcTemplate jdbc) {
        if (!indexExists(jdbc)) {
            jdbc.execute("create index " + INDEX + " on post (deleted_at, created_at)");
        }
    }

    private boolean indexExists(JdbcTemplate jdbc) {
        Integer n = jdbc.queryForObject("select count(*) from information_schema.statistics "
                + "where table_schema = database() and table_name = 'post' and index_name = ?", Integer.class, INDEX);
        return n != null && n > 0;
    }

    private Callable<Integer> inTx(TransactionTemplate tx, Callable<Integer> work) {
        return () -> tx.execute(status -> {
            try {
                return work.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private void appendExplain(StringBuilder sb, JdbcTemplate jdbc, String title, String sql) {
        sb.append(String.format("%n[EXPLAIN] %s%n", title));
        sb.append(String.format("%-6s %-10s %-34s %-9s %s%n", "table", "type", "key", "rows", "Extra"));
        for (Map<String, Object> r : jdbc.queryForList(sql)) {
            sb.append(String.format("%-6s %-10s %-34s %-9s %s%n",
                    r.get("table"), r.get("type"), r.get("key"), r.get("rows"), r.get("Extra")));
        }
    }

    private String report(List<Row> rows, String explain) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[도서 글 목록 측정] 글 %d개, 페이지 크기 %d, 시간은 %d회 중앙값(예열 2회 제외)%n", POSTS, PAGE, RUNS));
        sb.append(String.format("%-6s %-30s %-30s %-8s %-12s %s%n", "인덱스", "조건", "방식", "SQL 문", "읽은 엔티티", "ms"));
        for (Row r : rows) {
            sb.append(String.format("%-6s %-30s %-30s %-8d %-12d %.1f%n",
                    r.index(), r.label(), r.method(), r.sample().statements(), r.sample().entityLoads(), r.sample().millis()));
        }
        sb.append(explain);
        return sb.toString();
    }
}
