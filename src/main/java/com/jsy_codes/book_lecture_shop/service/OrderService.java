package com.jsy_codes.book_lecture_shop.service;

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
     * 주문
     */
    @Transactional
    public Long order(Long userId, Long itemId, int count) {

        //엔티티 조회
        User user = userRepository.findById(userId);
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));

        //배송정보 생성
        Delivery delivery = new Delivery();
        delivery.setAddress(user.getAddress());
        delivery.setStatus(DeliveryStatus.READY);

        //주문상품 생성
        OrderItem orderItem = OrderItem.createOrderItem(item, item.getPrice(), count);

        //주문 생성
        Order order = createOrder(user, delivery, orderItem);

        //주문 저장
        orderRepository.save(order);

        //주문한 책에 연결된 강의의 수강권 부여 (같은 트랜잭션)
        enrollmentService.grantForOrder(order);

        return order.getId();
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
