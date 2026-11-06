package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.cart.CartItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    /**
     * 담기를 DB 한 문장으로 처리한다: 없으면 삽입, 있으면 수량 증가.
     * "조회 후 삽입/수정"으로 나누면 동시에 담을 때 둘 다 "없다"고 보고 삽입해 유니크 제약 위반이 난다.
     * 유니크 키(user_id, item_id) 위에서 MySQL이 행 잠금으로 경합을 직렬화한다.
     */
    @Modifying
    @Query(value = """
            insert into cart_item (user_id, item_id, quantity, created_at)
            values (:userId, :itemId, :quantity, :now)
            on duplicate key update quantity = quantity + values(quantity)
            """, nativeQuery = true)
    void upsertQuantity(@Param("userId") Long userId, @Param("itemId") Long itemId,
                        @Param("quantity") int quantity, @Param("now") LocalDateTime now);

    Optional<CartItem> findByUserIdAndItemId(Long userId, Long itemId);

    /** 화면에서 상품 이름/가격을 쓰므로 상품을 함께 가져온다 (항목마다 추가 조회가 나가는 N+1 방지) */
    @Query("select ci from CartItem ci join fetch ci.item where ci.user.id = :userId order by ci.id")
    List<CartItem> findAllByUserId(@Param("userId") Long userId);
}
