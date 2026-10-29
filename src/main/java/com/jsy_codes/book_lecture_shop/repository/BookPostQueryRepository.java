package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

import static com.jsy_codes.book_lecture_shop.domain.post.QBookPost.bookPost;

/**
 * 도서 글 목록 조회 전용 (화면용 DTO). 정렬은 항상 (작성 시각 내림차순, id 내림차순)이다.
 *
 * 목록 쿼리는 일부러 SQL을 직접 쓴다. QueryDSL/JPQL로 쓰면 JOINED 상속 때문에
 * ORDER BY가 post.created_at(부모 테이블)과 book_post.id(자식 테이블)에 걸쳐 만들어지고,
 * 두 테이블에 걸친 정렬은 인덱스로 처리되지 않아 임시 테이블과 filesort를 쓴다(ADR-0004).
 * 정렬 컬럼을 모두 post 테이블에서 가져오면 post(deleted_at, created_at) 인덱스로 정렬 없이 읽는다.
 */
@Repository
@RequiredArgsConstructor
public class BookPostQueryRepository {

    private static final String SELECT = "select bp.id, p.title, p.content, bp.book_image_url, i.price, i.stock_quantity, p.created_at "
            + "from post p join book_post bp on bp.id = p.id join item i on i.item_id = bp.book_item_id "
            + "where p.deleted_at is null";
    private static final String ORDER = " order by p.created_at desc, p.id desc";

    private static final RowMapper<BookPostListRow> ROW = (rs, n) -> new BookPostListRow(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("content"),
            rs.getString("book_image_url"),
            rs.getInt("price"),
            rs.getInt("stock_quantity"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private final JPAQueryFactory queryFactory;
    private final JdbcTemplate jdbcTemplate;

    /**
     * offset 페이징(Page): 임의의 페이지로 이동할 수 있지만, 깊은 페이지일수록 앞 행을 읽고 버리는 비용이 든다.
     * 전체 개수 쿼리가 따로 나간다. 개수는 책 조인 없이 센다(글에는 항상 책이 연결되어 있다는 전제).
     */
    public Page<BookPostListRow> searchByPage(CategoryType categoryType, Pageable pageable) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(SELECT);
        appendCategory(sql, args, categoryType);
        sql.append(ORDER).append(" limit ? offset ?");
        args.add(pageable.getPageSize());
        args.add(pageable.getOffset());
        List<BookPostListRow> rows = jdbcTemplate.query(sql.toString(), ROW, args.toArray());

        Long total = queryFactory
                .select(bookPost.count())
                .from(bookPost)
                .where(bookPost.deletedAt.isNull(), categoryEq(categoryType))
                .fetchOne();

        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    /**
     * keyset 페이징: 앞 페이지의 마지막 글(cursor) 다음 글 size개. offset이 없어서 깊이와 상관없이 읽는 양이 같고,
     * 개수 쿼리도 없다. 대신 "n페이지로 점프"는 못 하고 다음 페이지만 갈 수 있다.
     * 다음 페이지가 있는지 알려고 size + 1개를 읽는다.
     */
    public BookPostSlice searchAfter(CategoryType categoryType, BookPostCursor cursor, int size) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(SELECT);
        appendCategory(sql, args, categoryType);
        if (cursor != null) {
            // 앞의 <= 조건은 논리적으로 중복이지만, 옵티마이저가 created_at 범위로 인덱스를 시작 위치부터 읽게 도와준다
            Timestamp at = Timestamp.valueOf(cursor.createdAt());
            sql.append(" and p.created_at <= ? and (p.created_at < ? or (p.created_at = ? and p.id < ?))");
            args.add(at);
            args.add(at);
            args.add(at);
            args.add(cursor.id());
        }
        sql.append(ORDER).append(" limit ?");
        args.add(size + 1);

        List<BookPostListRow> rows = jdbcTemplate.query(sql.toString(), ROW, args.toArray());
        boolean hasNext = rows.size() > size;
        List<BookPostListRow> page = hasNext ? new ArrayList<>(rows.subList(0, size)) : rows;
        String next = hasNext ? BookPostCursor.of(page.get(page.size() - 1)).encode() : null;
        return new BookPostSlice(page, next);
    }

    private void appendCategory(StringBuilder sql, List<Object> args, CategoryType categoryType) {
        if (categoryType != null) {
            sql.append(" and bp.category_type = ?");
            args.add(categoryType.name());
        }
    }

    private BooleanExpression categoryEq(CategoryType categoryType) {
        return categoryType != null ? bookPost.categoryType.eq(categoryType) : null;
    }
}
