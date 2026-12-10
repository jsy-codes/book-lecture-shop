package com.jsy_codes.book_lecture_shop.exception.handler;

import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import com.jsy_codes.book_lecture_shop.exception.InvalidPaymentStateException;
import com.jsy_codes.book_lecture_shop.exception.InvalidPostRequestException;
import com.jsy_codes.book_lecture_shop.exception.InvalidPostStateException;
import com.jsy_codes.book_lecture_shop.exception.InvalidProgressRequestException;
import com.jsy_codes.book_lecture_shop.exception.NotEnoughStockException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;

@ControllerAdvice
public class GlobalExceptionHandler {

    /** 권한 없는 요청 -> 403 (예전에는 상태 코드 없이 200으로 오류 화면을 보냈다) */
    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String handleAccessDenied(AccessDeniedException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }

    /** 없는 대상 요청 -> 404 */
    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNotFound(ResourceNotFoundException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/404";
    }

    /** 잘못된 주문 요청 값 -> 400 */
    @ExceptionHandler(InvalidOrderRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String handleInvalidOrderRequest(InvalidOrderRequestException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }

    /** 현재 주문 상태에서 할 수 없는 동작 -> 409 */
    @ExceptionHandler(InvalidOrderStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String handleInvalidOrderState(InvalidOrderStateException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }

    /** 현재 결제 상태에서 할 수 없는 동작 -> 409 */
    @ExceptionHandler(InvalidPaymentStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String handleInvalidPaymentState(InvalidPaymentStateException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }

    /** 재고 부족은 서버 오류가 아니라 요청이 현재 상태와 충돌하는 것 -> 409 */
    @ExceptionHandler(NotEnoughStockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String handleNotEnoughStock(NotEnoughStockException e, Model model) {
        model.addAttribute("errorMessage", "재고가 부족합니다.");
        return "error/alert.html";
    }

    /** 잘못된 진도 저장 요청 값 -> 400 */
    @ExceptionHandler(InvalidProgressRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String handleInvalidProgressRequest(InvalidProgressRequestException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }

    /** 잘못된 게시글 요청 값 -> 400 */
    @ExceptionHandler(InvalidPostRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String handleInvalidPostRequest(InvalidPostRequestException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }

    /** 현재 게시글 상태에서 할 수 없는 동작 -> 409 */
    @ExceptionHandler(InvalidPostStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String handleInvalidPostState(InvalidPostStateException e, Model model) {
        model.addAttribute("errorMessage", e.getMessage());
        return "error/alert.html";
    }
}
