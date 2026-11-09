package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.*;

import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.stock.StockStrategy;
import com.jsy_codes.book_lecture_shop.repository.UserRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderListRow;
import com.jsy_codes.book_lecture_shop.repository.OrderQueryRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderSearch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderQueryRepository orderQueryRepository;
    private final UserRepository userRepository;
    private final StockStrategy stockStrategy;
    private final ItemRepository itemRepository;
    private final EnrollmentService enrollmentService;

    /** 주문 후 결제 기한. app.order.payment-timeout(ISO-8601, 예: PT15M)으로 바꾼다. */
    @org.springframework.beans.factory.annotation.Value("${app.order.payment-timeout:PT15M}")
    private java.time.Duration paymentTimeout = java.time.Duration.ofMinutes(15);

    public int getDiscount(User User,int price){ return orderRepository.discount(User,price); }

    /**
     * 단일 상품 주문 (여러 상품 주문의 특수한 경우)
     */
    @Transactional
    public Long order(Long userId, Long itemId, int count) {
        return order(userId, List.of(new OrderLine(itemId, count)));
    }

    /**
     * 여러 상품 주문. 한 트랜잭션에서 처리하므로 한 상품이라도 실패(재고 부족, 없는 상품)하면
     * 앞서 차감한 재고까지 모두 되돌아가고 주문은 만들어지지 않는다.
     */
    @Transactional
    public Long order(Long userId, List<OrderLine> lines) {
        List<OrderLine> merged = mergeLines(lines);

        //엔티티 조회
        User user = userRepository.findById(userId);

        //배송정보 생성
        Delivery delivery = new Delivery();
        delivery.setAddress(user.getAddress());
        delivery.setStatus(DeliveryStatus.READY);

        //주문상품 생성 (상품 ID 순서로 처리한다. 락을 쓰는 방식에서 잠금 순서를 일정하게 해 교착 상태를 피한다)
        OrderItem[] orderItems = merged.stream()
                .map(line -> stockStrategy.reserve(line.itemId(), line.count()))
                .toArray(OrderItem[]::new);

        //주문 생성
        Order order = createOrder(user, delivery, orderItems);

        //주문 저장. 결제 대기 상태로 만들고 재고는 이미 잡았다. 수강권은 결제가 끝나야 부여한다(PaymentService).
        orderRepository.save(order);

        return order.getId();
    }

    /** 요청 검증: 비어 있지 않아야 하고 수량은 1 이상. 같은 상품은 수량을 합치고 상품 ID 순으로 정렬한다. */
    private List<OrderLine> mergeLines(List<OrderLine> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new InvalidOrderRequestException("주문할 상품이 없습니다.");
        }
        Map<Long, Integer> countByItem = new TreeMap<>();
        for (OrderLine line : lines) {
            if (line.itemId() == null) {
                throw new InvalidOrderRequestException("상품을 선택해 주세요.");
            }
            if (line.count() <= 0) {
                throw new InvalidOrderRequestException("주문 수량은 1개 이상이어야 합니다.");
            }
            countByItem.merge(line.itemId(), line.count(), Integer::sum);
        }
        return countByItem.entrySet().stream()
                .map(e -> new OrderLine(e.getKey(), e.getValue()))
                .toList();
    }

    //==생성 메서드==//
    public Order createOrder(User user, Delivery delivery, OrderItem... orderItems) {
        Order order = new Order();
        order.setUser(user);
        order.setDelivery(delivery);
        for (OrderItem orderItem : orderItems) {
            order.addOrderItem(orderItem);
        }
        order.applyPricing(getDiscount(user, order.calculateItemsTotal()));
        // 결제 대기로 시작한다. 기한 안에 결제되지 않으면 만료되어 잡아 둔 재고가 돌아온다 (ADR-0003)
        order.setStatus(OrderStatus.PENDING_PAYMENT);
        order.setExpiresAt(LocalDateTime.now().plus(paymentTimeout));

       // user.updatedBalance(totalPrice-discountPrice);
       // user.setOrderCount(User.getOrderCount()+1);
        order.setOrderDate(LocalDateTime.now());
        return order;
    }

    /**
     * 주문 취소
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)   // 수강권 회수가 다른 취소의 커밋 결과를 봐야 한다
    public void cancelOrder(Long orderId) {
        cancel(orderId, false, null);
    }

    //검색
    public Page<OrderListRow> findOrderRows(OrderSearch orderSearch, Pageable pageable) {
        return orderQueryRepository.search(orderSearch, pageable);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)   // 수강권 회수가 다른 취소의 커밋 결과를 봐야 한다
    public void cancelOrder(Long orderId, Long requesterId) {
        cancel(orderId, true, requesterId);
    }

    /**
     * 취소 공통 처리. enforceOwner가 true면 requesterId가 주문자와 같아야 한다(null이면 거부). false는 내부 호출용이다.
     * <ol>
     *   <li>주문 행을 먼저 잠근다. 같은 주문의 중복 취소는 여기서 한 줄로 서고, 뒤 요청은 CANCELED를 보고 409가 된다.</li>
     *   <li>주문에 담긴 상품 행을 상품 ID 순서로 잠근다. 재고 복구가 같은 상품의 다른 주문/취소와 겹쳐도 갱신이 손실되지 않고,
     *       주문 생성(상품 ID 순서로 잠금)과 잠금 순서가 같아 교착 상태가 생기지 않는다.</li>
     * </ol>
     */
    private void cancel(Long orderId, boolean enforceOwner, Long requesterId) {
        Order order = orderId == null ? null : orderRepository.findByIdForUpdate(orderId);
        if (order == null) {
            throw new ResourceNotFoundException("주문", orderId);
        }
        //주문자 본인만 취소할 수 있다.
        if (enforceOwner && !order.getUser().getId().equals(requesterId)) {
            throw new AccessDeniedException("본인의 주문만 취소할 수 있습니다.");
        }
        //재고를 되돌릴 상품 행을 ID 순서로 잠근다 (이 시점에 처음 읽으므로 최신 재고를 본다)
        order.getOrderItems().stream()
                .map(orderItem -> orderItem.getItem().getId())
                .distinct()
                .sorted()
                .forEach(itemRepository::findByIdForUpdate);
        //주문 취소
        order.cancel();
        //수강권 회수 (같은 트랜잭션). 취소된 상태가 반영된 뒤에 호출해야 한다
        enrollmentService.revokeForCancelledOrder(order);
    }
}
