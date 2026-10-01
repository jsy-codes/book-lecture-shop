package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.BookPost;
import com.jsy_codes.book_lecture_shop.domain.post.NoticePost;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.domain.user.Role;
import com.jsy_codes.book_lecture_shop.dto.BookPostDto;
import com.jsy_codes.book_lecture_shop.repository.BookPostRepository;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.UserRepository;
import com.jsy_codes.book_lecture_shop.security.SecurityUtil;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.nio.file.AccessDeniedException;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class BookPostService {

    private final BookPostRepository bookPostRepository;
    private final UserRepository userRepository;
    private final UserService userService;
    private final ItemService itemService;
    private final ItemRepository itemRepository;

    @Transactional
    public Long createBookPost(BookPostDto dto) throws AccessDeniedException {
        Long userId = SecurityUtil.getCurrentUserId();
        User user = userRepository.findById(userId);
        if (user == null) {
            throw new IllegalArgumentException("사용자 없음");
        }

        if (!userService.hasAnyRole(user, Role.ADMIN,Role.AUTHOR)) {
            throw new AccessDeniedException("작성 권한 없음");
        }
        Book book = new Book();
        book.setName(dto.getTitle());
        book.setPrice(dto.getPrice());
        book.setStockQuantity(dto.getStockQuantity());
        book.setAuthor(dto.getAuthor());
        book.setIsbn(dto.getIsbn());

        itemService.saveItem(book);
        BookPost post = new BookPost();

        post.setTitle(dto.getTitle());
        post.setContent(dto.getContent());
        post.setBookImageUrl(dto.getBookImageUrl());
        post.setBook(book);
        post.setWriter(user);
        post.setCreatedAt(LocalDateTime.now());

        bookPostRepository.save(post);
        return post.getId();
    }
    @Transactional
    public Long createBookPostInit(BookPostDto dto, User writer) {

        Book book = new Book();
        book.setName(dto.getTitle());
        book.setPrice(dto.getPrice());
        book.setStockQuantity(dto.getStockQuantity());
        book.setAuthor(writer);
        book.setIsbn(dto.getIsbn());

        itemRepository.save(book);

        BookPost post = new BookPost();

        post.setTitle(dto.getTitle());
        post.setContent(dto.getContent());
        post.setBookImageUrl(dto.getBookImageUrl());
        post.setBook(book);
        post.setCategoryType(dto.getCategory());
        post.setWriter(writer);
        post.setCreatedAt(LocalDateTime.now());

        bookPostRepository.save(post);

        return post.getId();
    }

    public List<BookPost> findAll() {
        return bookPostRepository.findAll();
    }

    public BookPost getBookPostById(Long id) {
        return bookPostRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("게시글", id));
    }

    public List<BookPost> getBookPostList(CategoryType categoryType) {
        if(categoryType == null){
            return bookPostRepository.findAll();
        }
        return bookPostRepository.findByCategoryType(categoryType);
    }

    public void deleteBookPost(User user, Long id) {
        BookPost post = bookPostRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("게시글", id));

        if (user.getRole() != Role.ADMIN) {
            throw new org.springframework.security.access.AccessDeniedException("삭제 권한 없음");
        }

        post.delete();
    }

    public Page<BookPost> findActiveBookPosts(Pageable pageable) {

        return bookPostRepository.findActiveBookPosts(pageable);
    }

    /** categoryType이 null이면 전체, 아니면 해당 카테고리만 조회한다 */
    public Page<BookPost> findActiveBookPosts(CategoryType categoryType, Pageable pageable) {
        if (categoryType == null) {
            return bookPostRepository.findActiveBookPosts(pageable);
        }
        return bookPostRepository.findActiveBookPostsByCategoryType(categoryType, pageable);
    }
}
