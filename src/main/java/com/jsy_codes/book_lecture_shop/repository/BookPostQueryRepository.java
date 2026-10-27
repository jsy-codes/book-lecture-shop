package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

import static com.jsy_codes.book_lecture_shop.domain.item.QBook.book;
import static com.jsy_codes.book_lecture_shop.domain.post.QBookPost.bookPost;

/** 도서 글 목록 조회 전용 (화면용 DTO). 정렬은 항상 (작성 시각 내림차순, id 내림차순)이다. */
@Repository
@RequiredArgsConstructor
public class BookPostQueryRepository {

    private final JPAQueryFactory queryFactory;

    /**
     * offset 페이징(Page): 임의의 페이지로 이동할 수 있지만, 깊은 페이지일수록 앞 행을 읽고 버리는 비용이 든다.
     * 전체 개수 쿼리가 따로 나간다. 개수는 책 조인 없이 센다(글에는 항상 책이 연결되어 있다는 전제).
     */
    public Page<BookPostListRow> searchByPage(CategoryType categoryType, Pageable pageable) {
        List<BookPostListRow> rows = baseQuery(categoryType, null)
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize())
                .fetch();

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
        List<BookPostListRow> rows = baseQuery(categoryType, cursor)
                .limit(size + 1L)
                .fetch();

        boolean hasNext = rows.size() > size;
        List<BookPostListRow> page = hasNext ? new ArrayList<>(rows.subList(0, size)) : rows;
        String next = hasNext ? BookPostCursor.of(page.get(page.size() - 1)).encode() : null;
        return new BookPostSlice(page, next);
    }

    private JPAQuery<BookPostListRow> baseQuery(CategoryType categoryType, BookPostCursor cursor) {
        return queryFactory
                .select(Projections.constructor(BookPostListRow.class,
                        bookPost.id,
                        bookPost.title,
                        bookPost.content,
                        bookPost.bookImageUrl,
                        book.price,
                        book.stockQuantity,
                        bookPost.createdAt))
                .from(bookPost)
                .join(bookPost.book, book)
                .where(bookPost.deletedAt.isNull(), categoryEq(categoryType), after(cursor))
                .orderBy(bookPost.createdAt.desc(), bookPost.id.desc());
    }

    private BooleanExpression categoryEq(CategoryType categoryType) {
        return categoryType != null ? bookPost.categoryType.eq(categoryType) : null;
    }

    /**
     * cursor보다 뒤의 글: 더 오래됐거나, 같은 시각이면서 id가 더 작은 글.
     * 앞의 loe 조건은 논리적으로 중복이지만, 옵티마이저가 created_at 범위로 인덱스를 시작 위치부터 읽게 도와준다.
     */
    private BooleanExpression after(BookPostCursor cursor) {
        if (cursor == null) {
            return null;
        }
        return bookPost.createdAt.loe(cursor.createdAt())
                .and(bookPost.createdAt.lt(cursor.createdAt())
                        .or(bookPost.createdAt.eq(cursor.createdAt()).and(bookPost.id.lt(cursor.id()))));
    }
}
