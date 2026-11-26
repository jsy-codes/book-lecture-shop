package com.jsy_codes.book_lecture_shop.support;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 성능 측정용 대량 데이터를 JDBC 배치로 넣고 지운다. ID를 직접 정해서 넣으므로(현재 최댓값 + 1부터) 빠르다.
 * 만든 행은 이름/이메일 접두사(PERF, perf-)로 구분해서 cleanup()이 지운다.
 */
public class PerfData {

    public static final String EMAIL_PATTERN = "perf-%@test.local";

    private final JdbcTemplate jdbc;

    public PerfData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private long nextId(String table, String column) {
        Long max = jdbc.queryForObject("select coalesce(max(" + column + "), 0) from " + table, Long.class);
        return max + 1;
    }

    public Long createUser(String email) {
        jdbc.update("insert into users (order_count, created_at, email, name, password, role) "
                + "values (0, now(6), ?, ?, ?, 'USER')", email, "PERF 회원", "{noop}pw");
        return jdbc.queryForObject("select user_id from users where email = ?", Long.class, email);
    }

    /** 회원 count명을 한 번에 넣고 ID 목록을 돌려준다. 이메일은 prefix + 번호. */
    public List<Long> createUsers(String prefix, int count) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(new Object[]{prefix + i + "@test.local", "PERF 회원", "{noop}pw"});
        }
        jdbc.batchUpdate("insert into users (order_count, created_at, email, name, password, role) "
                + "values (0, now(6), ?, ?, ?, 'USER')", rows);
        return jdbc.queryForList("select user_id from users where email like ? order by user_id", Long.class, prefix + "%@test.local");
    }

    /** 책 상품 count개를 넣고 ID 목록을 돌려준다. */
    public List<Long> createItems(int count) {
        long base = nextId("item", "item_id");
        List<Object[]> rows = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            long id = base + i;
            ids.add(id);
            rows.add(new Object[]{id, "PERF 상품 " + id, 10000, 1000});
        }
        jdbc.batchUpdate("insert into item (item_id, dtype, name, price, stock_quantity, version) "
                + "values (?, 'Book', ?, ?, ?, 0)", rows);
        return ids;
    }

    /**
     * 한 회원의 주문 orders건을 넣는다. 주문마다 상품 itemsPerOrder개(수량 1, 2, 3...)가 있고
     * 상태는 PAID, PENDING_PAYMENT, CANCELED를 돌아가며 쓴다. 주문일은 최근 순으로 1분씩 벌어진다.
     */
    public void createOrders(Long userId, List<Long> itemIds, int orders, int itemsPerOrder) {
        long orderBase = nextId("orders", "id");
        long deliveryBase = nextId("delivery", "delivery_id");
        long orderItemBase = nextId("order_item", "order_item_id");
        String[] statuses = {"PAID", "PENDING_PAYMENT", "CANCELED"};
        LocalDateTime now = LocalDateTime.now();

        List<Object[]> deliveries = new ArrayList<>();
        List<Object[]> orderRows = new ArrayList<>();
        List<Object[]> orderItems = new ArrayList<>();
        long orderItemId = orderItemBase;
        for (int i = 0; i < orders; i++) {
            long orderId = orderBase + i;
            long deliveryId = deliveryBase + i;
            deliveries.add(new Object[]{deliveryId, "서울", "PERF로 " + i, "12345"});
            int total = 0;
            for (int k = 0; k < itemsPerOrder; k++) {
                int count = k + 1;
                long itemId = itemIds.get((i * itemsPerOrder + k) % itemIds.size());
                orderItems.add(new Object[]{orderItemId++, itemId, orderId, 10000, count});
                total += 10000 * count;
            }
            orderRows.add(new Object[]{orderId, userId, deliveryId, total,
                    Timestamp.valueOf(now.minusMinutes(i)), statuses[i % statuses.length]});
        }
        jdbc.batchUpdate("insert into delivery (delivery_id, city, street, zipcode, status) values (?, ?, ?, ?, 'READY')",
                deliveries);
        jdbc.batchUpdate("insert into orders (id, user_user_id, delivery_id, total_price, discount_amount, order_date, status) "
                + "values (?, ?, ?, ?, 0, ?, ?)", orderRows);
        jdbc.batchUpdate("insert into order_item (order_item_id, item_id, order_id, order_price, count) "
                + "values (?, ?, ?, ?, ?)", orderItems);
    }

    /**
     * 도서 게시글 count개를 MySQL 안에서 재귀 쿼리로 한 번에 만든다 (수십만 건도 수 초).
     * 카테고리는 번갈아 쓰고 10개 중 1개는 삭제(soft delete) 상태다. 번호가 클수록 오래된 글이다.
     * itemIds는 createItems가 만든 연속 ID여야 한다(책 연결을 순환시킨다).
     */
    public void createBookPosts(int count, List<Long> itemIds) {
        long base = nextId("post", "id");
        long firstItem = itemIds.get(0);
        int itemCount = itemIds.size();
        String seq = "with recursive seq(n) as (select 0 union all select n + 1 from seq where n < " + (count - 1) + ") ";
        String insertPost = "insert into post (id, title, content, created_at, deleted_at) " + seq
                + "select " + base + " + n, concat('PERF 책 글 ', n), concat('PERF 내용 ', n), "
                + "timestampadd(second, -n, now(6)), "
                + "if(n % 10 = 9, timestampadd(second, -n, now(6)), null) from seq";
        String insertBookPost = "insert into book_post (id, category_type, book_item_id, book_image_url) " + seq
                + "select " + base + " + n, if(n % 2 = 0, 'INFO_PROCESS', 'SQLD'), "
                + firstItem + " + (n % " + itemCount + "), '/images/perf.png' from seq";
        // cte_max_recursion_depth는 세션 설정이라 같은 커넥션에서 실행해야 한다
        jdbc.execute((ConnectionCallback<Void>) con -> {
            try (Statement st = con.createStatement()) {
                st.execute("set session cte_max_recursion_depth = " + Math.max(count, 1000));
                st.executeUpdate(insertPost);
                st.executeUpdate(insertBookPost);
            }
            return null;
        });
    }

    /** 방금 넣은 데이터로 MySQL 통계를 갱신한다. 안 하면 EXPLAIN과 실행 계획이 빈 테이블 기준으로 나온다. */
    public void analyze() {
        jdbc.queryForList("analyze table post, book_post, orders, order_item, item, users");
    }

    /** 이 클래스가 만든 모든 행을 지운다. 이전 실행이 중간에 끝났어도 안전하다. */
    public void cleanup() {
        String perfUsers = "select user_id from users where email like '" + EMAIL_PATTERN + "'";
        jdbc.update("delete from book_post where id in (select id from post where title like 'PERF %')");
        jdbc.update("delete from post where title like 'PERF %'");
        jdbc.update("delete from order_item where order_id in (select id from orders where user_user_id in (" + perfUsers + "))");
        List<Long> deliveryIds = jdbc.queryForList(
                "select delivery_id from orders where user_user_id in (" + perfUsers + ")", Long.class);
        jdbc.update("delete from orders where user_user_id in (" + perfUsers + ")");
        for (int from = 0; from < deliveryIds.size(); from += 500) {
            List<Long> chunk = deliveryIds.subList(from, Math.min(from + 500, deliveryIds.size()));
            jdbc.update("delete from delivery where delivery_id in ("
                    + String.join(",", chunk.stream().map(String::valueOf).toList()) + ")");
        }
        jdbc.update("delete from lecture_progress where user_id in (" + perfUsers + ")");
        jdbc.update("delete from enrollment where user_id in (" + perfUsers + ")");
        jdbc.update("delete from users where email like '" + EMAIL_PATTERN + "'");
        jdbc.update("delete from item where name like 'PERF %'");
    }
}
