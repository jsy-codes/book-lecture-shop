package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.repository.OrderListRow;
import com.jsy_codes.book_lecture_shop.repository.OrderQueryRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderSearch;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.PerfData;
import com.jsy_codes.book_lecture_shop.support.QueryStats;
import com.jsy_codes.book_lecture_shop.support.QueryStats.Sample;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 5 주문 목록 개선 단계별 측정 (ADR-0004).
 * 같은 데이터에서 "현재 방식 -> 컬렉션 fetch join -> ToOne fetch join + batch size -> DTO" 를 같은 방식으로 잰다.
 * 화면이 읽는 값(회원명, 대표 상품 이름/가격/수량, 결제금액)을 실제로 읽어야 지연 로딩 쿼리가 나가므로 트랜잭션 안에서 값을 읽는다.
 * {@code ./gradlew performanceTest --tests "*OrderListStagesTest"}
 */
@Tag("performance")
class OrderListStagesTest extends IntegrationTestBase {

    static final int[] ORDER_SIZES = {100, 1000};
    static final int ITEMS_PER_ORDER = 3;
    static final int PAGE_SIZE = 20;
    static final int RUNS = 5;

    @Autowired EntityManagerFactory emf;
    @Autowired EntityManager em;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager txManager;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderQueryRepository orderQueryRepository;

    private record Row(String stage, String detail, Sample sample) {
    }

    @Test
    @DisplayName("주문 목록: 단계별 SQL 문 수, 읽어 들인 엔티티 수, 시간")
    void stages() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        PerfData data = new PerfData(jdbc);
        QueryStats stats = new QueryStats(emf);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setReadOnly(true);
        List<Row> rows = new ArrayList<>();
        StringBuilder explain = new StringBuilder();

        data.cleanup();
        try {
            List<Long> itemIds = data.createItems(100);
            for (int n : ORDER_SIZES) {
                String email = "perf-orders-" + n + "@test.local";
                Long userId = data.createUser(email);
                data.createOrders(userId, itemIds, n, ITEMS_PER_ORDER);
                data.analyze();
                String d = "주문 " + n + "건";

                OrderSearch search = new OrderSearch();
                search.setEmail(email);

                // 0) 현재 방식: 전부(최대 1000) 읽고 연관 데이터는 화면에서 지연 로딩
                rows.add(new Row("0 현재(N+1)", d + ", 전체", stats.measure(inTx(tx, () -> touch(
                        legacyFindAll(search))), RUNS)));

                // 1) 컬렉션 fetch join: 쿼리는 1번이지만 주문 x 상품 행이 된다
                rows.add(new Row("1 컬렉션 fetch join", d + ", 전체", stats.measure(inTx(tx, () -> touch(
                        collectionFetchJoin(email, 0))), RUNS)));
                // 1') 같은 쿼리에 페이징: 20건만 받는데 DB는 LIMIT 없이 모두 가져오고 메모리에서 자른다(Hibernate 경고 HHH90003004)
                rows.add(new Row("1' 컬렉션 fetch join+페이징", d + ", 페이지 " + PAGE_SIZE, stats.measure(inTx(tx, () -> touch(
                        collectionFetchJoin(email, PAGE_SIZE))), RUNS)));

                // 2) ToOne(회원)만 fetch join + default_batch_fetch_size: 페이징은 DB가, 컬렉션은 IN 쿼리로 묶어서
                rows.add(new Row("2 ToOne fetch join+batch", d + ", 전체", stats.measure(inTx(tx, () -> touch(
                        toOneFetchJoin(email, 1000))), RUNS)));
                rows.add(new Row("2' ToOne fetch join+batch", d + ", 페이지 " + PAGE_SIZE, stats.measure(inTx(tx, () -> touch(
                        toOneFetchJoin(email, PAGE_SIZE))), RUNS)));

                // 3) DTO 조회 (QueryDSL): 화면에 필요한 값만, 목록 1번 + 개수 1번
                rows.add(new Row("3 DTO(QueryDSL)", d + ", 페이지 " + PAGE_SIZE + " (+개수 쿼리)", stats.measure(inTx(tx, () ->
                        orderQueryRepository.search(search, PageRequest.of(0, PAGE_SIZE)).getContent().size()), RUNS)));

                verifySameAsEntityVersion(tx, search, email);
            }

            String sql = "explain select o.id from orders o join users u on u.user_id = o.user_user_id "
                    + "where u.email = 'perf-orders-1000@test.local' order by o.id desc limit 20";
            explain.append(String.format("%n[EXPLAIN] 내 주문 목록 (id 내림차순 20건)%n"));
            explain.append(String.format("%-8s %-10s %-26s %-9s %s%n", "table", "type", "key", "rows", "Extra"));
            for (Map<String, Object> r : jdbc.queryForList(sql)) {
                explain.append(String.format("%-8s %-10s %-26s %-9s %s%n",
                        r.get("table"), r.get("type"), r.get("key"), r.get("rows"), r.get("Extra")));
            }
        } finally {
            data.cleanup();
        }

        String report = report(rows, explain.toString());
        System.out.println(report);
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build", "performance-report-orders.txt"), report, StandardCharsets.UTF_8);
    }

    // 주문 x 상품 행으로 불어난 결과를 distinct로 합친다. maxResults를 주면 페이징 문제가 드러난다.
    private List<Order> collectionFetchJoin(String email, int maxResults) {
        var query = em.createQuery("select distinct o from Order o"
                + " join fetch o.user u"
                + " join fetch o.orderItems oi"
                + " join fetch oi.item i"
                + " where u.email = :email order by o.id desc", Order.class)
                .setParameter("email", email);
        if (maxResults > 0) {
            query.setMaxResults(maxResults);
        }
        return query.getResultList();
    }

    private List<Order> toOneFetchJoin(String email, int maxResults) {
        return em.createQuery("select o from Order o join fetch o.user u"
                        + " where u.email = :email order by o.id desc", Order.class)
                .setParameter("email", email)
                .setMaxResults(maxResults)
                .getResultList();
    }

    /** 화면이 읽는 값을 읽는다. 지연 로딩이면 여기서 쿼리가 나간다. */
    private int touch(List<Order> orders) {
        long sink = 0;
        for (Order o : orders) {
            sink += o.getUser().getName().length();
            OrderItem first = o.getOrderItems().get(0);
            sink += first.getItem().getName().length() + first.getOrderPrice() + first.getCount() + o.getFinalPrice();
        }
        return orders.size() + (int) (sink & 0);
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

    /** 단계 0의 "이전 방식": 문자열 JPQL로 최대 1000건을 엔티티로 읽는다. 운영 코드에서는 제거했고 비교용으로만 남긴다. */
    private List<Order> legacyFindAll(OrderSearch search) {
        String jpql = "select o from Order o join o.user u where u.email = :email";
        return em.createQuery(jpql, Order.class)
                .setParameter("email", search.getEmail())
                .setMaxResults(1000)
                .getResultList();
    }

    /** DTO 쿼리가 엔티티로 읽은 첫 페이지와 같은 주문, 같은 대표 상품을 돌려주는지 확인한다. */
    private void verifySameAsEntityVersion(TransactionTemplate tx, OrderSearch search, String email) {
        tx.executeWithoutResult(status -> {
            List<Order> orders = toOneFetchJoin(email, PAGE_SIZE);
            List<OrderListRow> dto = orderQueryRepository.search(search, PageRequest.of(0, PAGE_SIZE)).getContent();
            assertThat(dto).hasSameSizeAs(orders);
            for (int i = 0; i < dto.size(); i++) {
                Order o = orders.get(i);
                OrderItem first = o.getOrderItems().stream()
                        .min(java.util.Comparator.comparing(OrderItem::getId)).orElseThrow();
                assertThat(dto.get(i).id()).isEqualTo(o.getId());
                assertThat(dto.get(i).itemName()).isEqualTo(first.getItem().getName());
                assertThat(dto.get(i).orderPrice()).isEqualTo(first.getOrderPrice());
                assertThat(dto.get(i).count()).isEqualTo(first.getCount());
                assertThat(dto.get(i).finalPrice()).isEqualTo(o.getFinalPrice());
            }
        });
    }

    private String report(List<Row> rows, String explain) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[주문 목록 단계별 측정] 시간은 %d회 중앙값(예열 2회 제외), 트랜잭션 안에서 화면이 읽는 값까지 읽음%n", RUNS));
        sb.append(String.format("%-28s %-9s %-12s %-10s %-10s %s%n", "단계", "SQL 문", "읽은 엔티티", "반환 건수", "ms", "조건"));
        for (Row r : rows) {
            sb.append(String.format("%-28s %-9d %-12d %-10d %-10.1f %s%n",
                    r.stage(), r.sample().statements(), r.sample().entityLoads(), r.sample().bytes(),
                    r.sample().millis(), r.detail()));
        }
        sb.append(explain);
        return sb.toString();
    }
}
