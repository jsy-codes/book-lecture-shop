package com.jsy_codes.book_lecture_shop.repository;


import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.BookPost;
import com.jsy_codes.book_lecture_shop.domain.post.NoticePost;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.dto.BookPostDto;
import jakarta.persistence.EntityManager;
import jakarta.persistence.NoResultException;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface BookPostRepository extends JpaRepository<BookPost, Long> {

    List<BookPost> findByCategoryType(CategoryType categoryType);

    @Query("""
        SELECT bp FROM BookPost bp
        WHERE bp.deletedAt IS NULL
        ORDER BY bp.createdAt DESC, bp.id DESC
        """)
    Page<BookPost> findActiveBookPosts(Pageable pageable);

    @Query("""
        SELECT bp FROM BookPost bp
        WHERE bp.deletedAt IS NULL
          AND bp.categoryType = :categoryType
        ORDER BY bp.createdAt DESC, bp.id DESC
        """)
    Page<BookPost> findActiveBookPostsByCategoryType(@Param("categoryType") CategoryType categoryType, Pageable pageable);
}