package com.jsy_codes.book_lecture_shop.repository;


import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

@Repository
public interface ItemRepository extends JpaRepository<Item, Long> {

    /** 주문 폼 드롭다운용: id와 이름만 이름순으로 읽는다. 읽을 개수는 pageable로 제한한다. */
    @Query("select new com.jsy_codes.book_lecture_shop.repository.ItemOption(i.id, i.name) from Item i order by i.name, i.id")
    List<ItemOption> findOptions(org.springframework.data.domain.Pageable pageable);

    /** 재고 차감용: 행을 SELECT ... FOR UPDATE로 잠그고 읽는다. 트랜잭션 안에서만 호출해야 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Item i where i.id = :id")
    Optional<Item> findByIdForUpdate(@Param("id") Long id);


    /**
     * 재고 차감용 조건부 UPDATE: 재고가 충분할 때만 DB가 직접 빼고, 영향 받은 행 수(1 또는 0)를 돌려준다.
     * 읽기와 쓰기가 한 문장이라 사이에 끼어들 틈이 없다. 0이면 재고 부족(또는 없는 상품)이다.
     */
    @Modifying
    @Query("update Item i set i.stockQuantity = i.stockQuantity - :count where i.id = :id and i.stockQuantity >= :count")
    int decreaseStockIfEnough(@Param("id") Long id, @Param("count") int count);
}
