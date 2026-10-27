package com.jsy_codes.book_lecture_shop.post;

import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.repository.BookPostCursor;
import com.jsy_codes.book_lecture_shop.repository.BookPostListRow;
import com.jsy_codes.book_lecture_shop.repository.BookPostQueryRepository;
import com.jsy_codes.book_lecture_shop.repository.BookPostSlice;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * keyset 페이징이 같은 시각에 만든 글에서도 중복이나 누락 없이 이어지는지 확인한다.
 * 25개 글을 모두 같은 작성 시각(가장 최신)으로 넣고, 10개씩 넘기면서 id 내림차순으로 이어지는지 본다.
 */
class BookPostKeysetIntegrationTest extends IntegrationTestBase {

    static final String PREFIX = "KEYSET ";

    @Autowired BookPostQueryRepository queryRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired DataSource dataSource;

    @AfterEach
    void cleanup() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("delete from book_post where id in (select id from post where title like '" + PREFIX + "%')");
        jdbc.update("delete from post where title like '" + PREFIX + "%'");
    }

    @Test
    @DisplayName("작성 시각이 모두 같은 글 25개를 10개씩 넘겨도 중복과 누락 없이 id 내림차순으로 이어진다")
    void pagesThroughPostsWithIdenticalCreatedAt() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Book book = new Book();
        book.setName(PREFIX + "book");
        book.setPrice(10000);
        book.setStockQuantity(10);
        itemRepository.save(book);

        for (int i = 0; i < 25; i++) {
            jdbc.update("insert into post (title, content, created_at) values (?, ?, '2099-01-01 00:00:00.000000')",
                    PREFIX + i, "내용");
        }
        List<Long> ids = jdbc.queryForList("select id from post where title like '" + PREFIX + "%' order by id desc", Long.class);
        for (Long id : ids) {
            jdbc.update("insert into book_post (id, category_type, book_item_id, book_image_url) values (?, 'SQLD', ?, '/x.png')",
                    id, book.getId());
        }

        List<Long> seen = new ArrayList<>();
        BookPostSlice first = queryRepository.searchAfter(null, null, 10);
        BookPostSlice second = queryRepository.searchAfter(null, BookPostCursor.parseOrNull(first.nextCursor()), 10);
        BookPostSlice third = queryRepository.searchAfter(null, BookPostCursor.parseOrNull(second.nextCursor()), 10);
        first.rows().forEach(r -> seen.add(r.id()));
        second.rows().forEach(r -> seen.add(r.id()));
        third.rows().stream().limit(5).forEach(r -> seen.add(r.id()));

        assertThat(seen).containsExactlyElementsOf(ids);
        assertThat(seen).doesNotHaveDuplicates();
        assertThat(first.rows()).extracting(BookPostListRow::id).isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(first.rows().get(0).price()).isEqualTo(10000);
    }

    @Test
    @DisplayName("커서 문자열은 인코딩과 해석이 서로 맞고, 잘못된 문자열은 첫 페이지로 취급한다")
    void cursorRoundTrip() {
        BookPostCursor cursor = new BookPostCursor(java.time.LocalDateTime.of(2026, 11, 29, 22, 0, 0, 123456000), 42L);

        assertThat(BookPostCursor.parseOrNull(cursor.encode())).isEqualTo(cursor);
        assertThat(BookPostCursor.parseOrNull("엉터리")).isNull();
        assertThat(BookPostCursor.parseOrNull("2026-11-29T22:00_abc")).isNull();
        assertThat(BookPostCursor.parseOrNull(null)).isNull();
    }
}
