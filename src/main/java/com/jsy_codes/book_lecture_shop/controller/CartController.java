package com.jsy_codes.book_lecture_shop.controller;

import com.jsy_codes.book_lecture_shop.domain.cart.CartItem;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.service.CartService;
import com.jsy_codes.book_lecture_shop.service.ItemService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 장바구니. 모든 요청은 로그인한 본인의 장바구니만 대상으로 한다 (userId는 세션에서 가져오고 파라미터로 받지 않는다). */
@Controller
@RequiredArgsConstructor
@RequestMapping("/cart")
public class CartController {

    private final CartService cartService;
    private final ItemService itemService;

    @GetMapping
    public String cart(@AuthenticationPrincipal CustomUserDetails user, Model model) {
        List<CartItem> items = cartService.getCart(user.getUserId());
        int total = items.stream().mapToInt(ci -> ci.getItem().getPrice() * ci.getQuantity()).sum();
        model.addAttribute("cartItems", items);
        model.addAttribute("total", total);
        model.addAttribute("items", itemService.findOrderOptions(null)); // 담기 폼의 상품 목록(id, 이름만, 이름순 200개)
        return "cart/cart";
    }

    @PostMapping("/items")
    public String add(@AuthenticationPrincipal CustomUserDetails user,
                      @RequestParam("itemId") Long itemId,
                      @RequestParam(value = "quantity", defaultValue = "1") int quantity) {
        cartService.add(user.getUserId(), itemId, quantity);
        return "redirect:/cart";
    }

    @PostMapping("/items/{itemId}")
    public String changeQuantity(@AuthenticationPrincipal CustomUserDetails user,
                                 @PathVariable Long itemId,
                                 @RequestParam("quantity") int quantity) {
        cartService.changeQuantity(user.getUserId(), itemId, quantity);
        return "redirect:/cart";
    }

    @PostMapping("/items/{itemId}/delete")
    public String remove(@AuthenticationPrincipal CustomUserDetails user, @PathVariable Long itemId) {
        cartService.remove(user.getUserId(), itemId);
        return "redirect:/cart";
    }

    @PostMapping("/checkout")
    public String checkout(@AuthenticationPrincipal CustomUserDetails user) {
        cartService.checkout(user.getUserId());
        return "redirect:/orders";
    }
}
