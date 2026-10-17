package com.jsy_codes.book_lecture_shop.domain;


import com.fasterxml.jackson.annotation.JsonIgnore;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayList;

@Entity
@Table(name = "orders")
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    private User user;

    private int totalPrice;      // 할인 전 주문 상품 금액 합계

    private int discountAmount;  // 적용된 할인 금액

    @JsonIgnore
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    @Builder.Default
    private List<OrderItem> orderItems = new ArrayList<>();

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL)
    @JoinColumn(name = "delivery_id")
    private Delivery delivery;

    @Enumerated(EnumType.STRING)
    private OrderStatus status; //주문상태 [PENDING_PAYMENT, PAID, CANCELED, EXPIRED]

    private LocalDateTime orderDate;

    /** 이 시각까지 결제되지 않으면 만료된다. 결제 대기 주문에만 의미가 있고, 기존 주문은 비어 있다. */
    private LocalDateTime expiresAt;




    //==연관관계 메서드==//
    public void setUser(User user) {
        this.user = user;
        user.getOrders().add(this);
    }

    public void addOrderItem(OrderItem orderItem) {

        orderItems.add(orderItem);
        orderItem.setOrder(this);
    }

    public void setDelivery(Delivery delivery) {
        this.delivery = delivery;
        delivery.setOrder(this);
    }

    //==비즈니스 로직==//
    /**
     * 주문 취소
     */
    public void cancel() {
        if (delivery.getStatus() == DeliveryStatus.COMP) {
            throw new InvalidOrderStateException("이미 배송완료된 상품은 취소가 불가능합니다.");
        }
        // 이미 취소된 주문이면 여기서 막힌다. 막지 않으면 재고가 한 번 더 복구된다.
        transitionTo(OrderStatus.CANCELED);
        for (OrderItem orderItem : orderItems) {
            orderItem.cancel();
        }
    }

    /** 결제 기한이 지났는가: 결제 대기 상태이면서 만료 시각이 now 이하 */
    public boolean isExpiredAt(LocalDateTime now) {
        return status == OrderStatus.PENDING_PAYMENT && expiresAt != null && !now.isBefore(expiresAt);
    }

    /** 결제 기한 초과로 주문을 닫는다. 결제 대기 주문만 가능하고, 잡아 둔 재고를 되돌린다. */
    public void expire() {
        transitionTo(OrderStatus.EXPIRED);
        for (OrderItem orderItem : orderItems) {
            orderItem.cancel();
        }
    }

    /** 결제 완료 처리 */
    public void markPaid() {
        transitionTo(OrderStatus.PAID);
    }

    private void transitionTo(OrderStatus next) {
        if (status == null || !status.canTransitionTo(next)) {
            throw new InvalidOrderStateException("주문 상태를 " + status + "에서 " + next + "(으)로 바꿀 수 없습니다.");
        }
        this.status = next;
    }

    /**
     * 주문 금액 확정: 상품 합계와 할인 금액을 저장한다.
     * 할인은 0 이상, 상품 합계 이하로 제한한다 (결제 금액이 음수가 되지 않게).
     */
    public void applyPricing(int discount) {
        this.totalPrice = calculateItemsTotal();
        this.discountAmount = Math.max(0, Math.min(discount, this.totalPrice));
    }

    //==조회 로직==//
    /** 주문 상품들의 금액 합계 (저장된 값이 아니라 항목에서 계산한다) */
    public int calculateItemsTotal() {
        int total = 0;
        for (OrderItem orderItem : orderItems) {
            total += orderItem.getTotalPrice();
        }
        return total;
    }

    /** 실제 결제할 금액 */
    public int getFinalPrice() {
        return totalPrice - discountAmount;
    }

}
