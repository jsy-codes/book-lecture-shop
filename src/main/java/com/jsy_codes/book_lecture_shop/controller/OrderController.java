package com.jsy_codes.book_lecture_shop.controller;


import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.repository.OrderListRow;
import com.jsy_codes.book_lecture_shop.repository.OrderSearch;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemService;
import com.jsy_codes.book_lecture_shop.service.OrderLine;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

@Controller
@RequiredArgsConstructor
public class OrderController {

    private static final int ORDER_PAGE_SIZE = 20;

    private final OrderService orderService;
    private final UserService userService;
    private final ItemService itemService;
    private final CourseService courseService;
    private final PaymentService paymentService;

    @GetMapping("/orders/new")
    public String createForm(@RequestParam(value = "itemId", required = false) Long itemId, Model model) {

        model.addAttribute("items", itemService.findOrderOptions(itemId));
        model.addAttribute("selectedItemId", itemId);

        return "order/orderForm";
    }
    @PostMapping("/orders")
    public String order(@AuthenticationPrincipal CustomUserDetails userDetails,
                        @RequestParam("itemId") List<Long> itemIds,
                        @RequestParam("count") List<Integer> counts) {
        // 같은 이름의 파라미터를 여러 개 보내면 여러 상품 주문이 된다 (itemId=1&count=2&itemId=5&count=1)
        if (itemIds.size() != counts.size()) {
            throw new InvalidOrderRequestException("상품과 수량의 개수가 맞지 않습니다.");
        }
        List<OrderLine> lines = new ArrayList<>();
        for (int i = 0; i < itemIds.size(); i++) {
            lines.add(new OrderLine(itemIds.get(i), counts.get(i)));
        }
        orderService.order(userDetails.getUserId(), lines);
        return "redirect:/orders";
    }

//    @PostMapping("/orders")
//    public String orderSearch(@AuthenticationPrincipal CustomUserDetails userDetails,
//                        @RequestParam("itemId") Long itemId,
//                        @RequestParam("count") int count) {
//
//        orderService.order(userDetails.getUserId(), itemId, count);
//        return "redirect:/orders";
//    }

    @GetMapping("/orders")
    public String orderList(@AuthenticationPrincipal CustomUserDetails userDetails,
                            @ModelAttribute("orderSearch") OrderSearch orderSearch,
                            @RequestParam(value = "page", defaultValue = "0") int page,
                            Model model) {
        orderSearch.setEmail(userDetails.getUsername());
        Page<OrderListRow> orders = orderService.findOrderRows(orderSearch, PageRequest.of(Math.max(page, 0), ORDER_PAGE_SIZE));

        model.addAttribute("page", orders);
        return "order/orderList";

    }

    @PostMapping("/orders/{orderId}/cancel")
    public String cancelOrder(@AuthenticationPrincipal CustomUserDetails userDetails,
                              @PathVariable("orderId") Long orderId) {
        orderService.cancelOrder(orderId, userDetails.getUserId());
        return "redirect:/orders";
    }

    /**
     * 결제. idempotencyKey는 결제 화면을 그릴 때 만든 값이라 같은 화면에서 버튼을 두 번 눌러도 같은 키로 들어온다.
     */
    @PostMapping("/orders/{orderId}/pay")
    public String pay(@AuthenticationPrincipal CustomUserDetails userDetails,
                      @PathVariable("orderId") Long orderId,
                      @RequestParam("idempotencyKey") String idempotencyKey) {
        paymentService.pay(userDetails.getUserId(), orderId, idempotencyKey);
        return "redirect:/orders";
    }
}
