package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.cart.CartItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    Optional<CartItem> findByUserIdAndItemId(Long userId, Long itemId);

    /** 화면에서 상품 이름/가격을 쓰므로 상품을 함께 가져온다 (항목마다 추가 조회가 나가는 N+1 방지) */
    @Query("select ci from CartItem ci join fetch ci.item where ci.user.id = :userId order by ci.id")
    List<CartItem> findAllByUserId(@Param("userId") Long userId);
}
