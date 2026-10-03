package com.jsy_codes.book_lecture_shop.cart;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.cart.CartItem;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.NotEnoughStockException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.CartService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/** 장바구니 담기/수량 변경/삭제/체크아웃과 회원 간 격리 */
class CartIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired CartService cartService;
    @Autowired UserService userService;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired DataSource dataSource;

    private JdbcTemplate jdbc;
    private User owner;
    private User other;
    private Book bookA;   // 10000원, 재고 10
    private Book bookB;   // 5000원, 재고 10

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM cart_item");   // 다른 테스트가 남긴 장바구니와 섞이지 않게 한다
        owner = userService.findByEmail("user1@bookify.com");
        other = userService.findByEmail("user2@bookify.com");
        bookA = newBook("장바구니 책 A", 10000, 10);
        bookB = newBook("장바구니 책 B", 5000, 10);
    }

    private Book newBook(String name, int price, int stock) {
        Book book = new Book();
        book.setName(name);
        book.setPrice(price);
        book.setStockQuantity(stock);
        book.setAuthor(userService.findByEmail("admin@bookify.com"));
        return itemRepository.save(book);
    }

    private int stockOf(Book book) {
        return itemRepository.findById(book.getId()).orElseThrow().getStockQuantity();
    }

    private int quantityOf(User user, Book book) {
        return cartService.getCart(user.getId()).stream()
                .filter(ci -> ci.getItem().getId().equals(book.getId()))
                .mapToInt(CartItem::getQuantity).sum();
    }

    @Test
    @DisplayName("담으면 장바구니에 들어가고, 같은 상품을 또 담으면 수량이 늘어 한 줄로 유지된다")
    void addAndMerge() {
        cartService.add(owner.getId(), bookA.getId(), 2);
        cartService.add(owner.getId(), bookA.getId(), 3);
        cartService.add(owner.getId(), bookB.getId(), 1);

        assertThat(cartService.getCart(owner.getId())).hasSize(2);
        assertThat(quantityOf(owner, bookA)).isEqualTo(5);
        assertThat(quantityOf(owner, bookB)).isEqualTo(1);
    }

    @Test
    @DisplayName("없는 상품을 담으면 404 예외, 0 이하 수량은 거부한다")
    void addValidation() {
        assertThatThrownBy(() -> cartService.add(owner.getId(), 999_999_999L, 1))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> cartService.add(owner.getId(), bookA.getId(), 0))
                .isInstanceOf(InvalidOrderRequestException.class);
        assertThat(cartService.getCart(owner.getId())).isEmpty();
    }

    @Test
    @DisplayName("수량 변경과 삭제가 동작한다")
    void changeQuantityAndRemove() {
        cartService.add(owner.getId(), bookA.getId(), 2);

        cartService.changeQuantity(owner.getId(), bookA.getId(), 7);
        assertThat(quantityOf(owner, bookA)).isEqualTo(7);

        cartService.remove(owner.getId(), bookA.getId());
        assertThat(cartService.getCart(owner.getId())).isEmpty();
    }

    @Test
    @DisplayName("다른 회원의 장바구니 항목은 변경/삭제할 수 없고(404), 목록에도 보이지 않는다")
    void cartsAreIsolatedBetweenUsers() {
        cartService.add(owner.getId(), bookA.getId(), 2);

        assertThat(cartService.getCart(other.getId())).isEmpty();
        assertThatThrownBy(() -> cartService.remove(other.getId(), bookA.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> cartService.changeQuantity(other.getId(), bookA.getId(), 9))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(quantityOf(owner, bookA)).isEqualTo(2);
    }

    @Test
    @DisplayName("체크아웃하면 주문이 만들어지고 재고가 차감되며 장바구니가 비워진다")
    void checkoutCreatesOrderAndClearsCart() {
        cartService.add(owner.getId(), bookA.getId(), 2);
        cartService.add(owner.getId(), bookB.getId(), 3);

        Long orderId = cartService.checkout(owner.getId());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_item WHERE order_id = ?", Integer.class, orderId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT total_price FROM orders WHERE id = ?", Integer.class, orderId))
                .isEqualTo(2 * 10000 + 3 * 5000);
        assertThat(stockOf(bookA)).isEqualTo(8);
        assertThat(stockOf(bookB)).isEqualTo(7);
        assertThat(cartService.getCart(owner.getId())).isEmpty();
    }

    @Test
    @DisplayName("체크아웃이 재고 부족으로 실패하면 주문도 재고 차감도 없고 장바구니는 그대로 남는다")
    void failedCheckoutKeepsCart() {
        cartService.add(owner.getId(), bookA.getId(), 2);
        cartService.add(owner.getId(), bookB.getId(), 11);   // B는 재고 10
        int ordersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE user_user_id = ?", Integer.class, owner.getId());

        assertThatThrownBy(() -> cartService.checkout(owner.getId())).isInstanceOf(NotEnoughStockException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE user_user_id = ?", Integer.class, owner.getId()))
                .isEqualTo(ordersBefore);
        assertThat(stockOf(bookA)).isEqualTo(10);
        assertThat(quantityOf(owner, bookA)).isEqualTo(2);
        assertThat(quantityOf(owner, bookB)).isEqualTo(11);
    }

    @Test
    @DisplayName("빈 장바구니는 체크아웃할 수 없다")
    void emptyCartCannotCheckout() {
        assertThatThrownBy(() -> cartService.checkout(owner.getId())).isInstanceOf(InvalidOrderRequestException.class);
    }

    @Test
    @DisplayName("화면 흐름: 담기 -> 장바구니 보기 -> 체크아웃, 비로그인은 로그인으로 이동")
    void webFlow() throws Exception {
        CustomUserDetails login = (CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com");

        mockMvc.perform(get("/cart")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/login"));

        mockMvc.perform(post("/cart/items").with(user(login)).with(csrf())
                        .param("itemId", String.valueOf(bookA.getId())).param("quantity", "2"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/cart"));

        mockMvc.perform(get("/cart").with(user(login)))
                .andExpect(status().isOk()).andExpect(view().name("cart/cart"));

        mockMvc.perform(post("/cart/checkout").with(user(login)).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/orders"));
        assertThat(stockOf(bookA)).isEqualTo(8);
        assertThat(cartService.getCart(owner.getId())).isEmpty();
    }
}
