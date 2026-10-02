package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.*;

import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.UserRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderSearch;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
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
    private final UserRepository userRepository;
    private final ItemRepository itemRepository;
    private final EnrollmentService enrollmentService;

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

        //주문상품 생성 (상품 ID 순서로 처리한다. 재고 락을 도입하면 같은 순서로 잠가야 교착 상태를 피할 수 있다)
        OrderItem[] orderItems = merged.stream()
                .map(line -> {
                    Item item = itemRepository.findById(line.itemId())
                            .orElseThrow(() -> new ResourceNotFoundException("상품", line.itemId()));
                    return OrderItem.createOrderItem(item, item.getPrice(), line.count());
                })
                .toArray(OrderItem[]::new);

        //주문 생성
        Order order = createOrder(user, delivery, orderItems);

        //주문 저장
        orderRepository.save(order);

        //주문한 책에 연결된 강의의 수강권 부여 (같은 트랜잭션)
        enrollmentService.grantForOrder(order);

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
        // 결제 단계가 생기기 전까지는 주문 즉시 결제 완료로 본다 (4단계에서 결제 완료 시점으로 분리)
        order.setStatus(OrderStatus.PENDING_PAYMENT);
        order.markPaid();

       // user.updatedBalance(totalPrice-discountPrice);
       // user.setOrderCount(User.getOrderCount()+1);
        order.setOrderDate(LocalDateTime.now());
        return order;
    }

    /**
     * 주문 취소
     */
    @Transactional
    public void cancelOrder(Long orderId) {
        //주문 엔티티 조회
        Order order = orderRepository.findById(orderId);
        if (order == null) {
            throw new ResourceNotFoundException("주문", orderId);
        }
        //주문 취소
        order.cancel();
        //수강권 회수 (같은 트랜잭션). 취소된 상태가 반영된 뒤에 호출해야 한다
        enrollmentService.revokeForCancelledOrder(order);
    }

    //검색
    public List<Order> findOrders(OrderSearch orderSearch) {
        return orderRepository.findAllByString(orderSearch);
    }

    @Transactional
    public void cancelOrder(Long orderId, Long requesterId) {
        //주문 엔티티 조회..
        Order order = orderRepository.findById(orderId);
        if (order == null) {
            throw new ResourceNotFoundException("주문", orderId);
        }
        //주문자 본인만 취소할 수 있다.
        if (!order.getUser().getId().equals(requesterId)) {
            throw new AccessDeniedException("본인의 주문만 취소할 수 있습니다.");
        }
        //주문 취소
        order.cancel();
        //수강권 회수 (같은 트랜잭션). 취소된 상태가 반영된 뒤에 호출해야 한다
        enrollmentService.revokeForCancelledOrder(order);
    }
}
