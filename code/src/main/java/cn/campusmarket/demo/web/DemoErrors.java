package cn.campusmarket.demo.web;

import java.util.NoSuchElementException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Profile("demo")
@RestControllerAdvice(
        assignableTypes = {
            DemoCatalogController.class,
            DemoTradeController.class,
            DemoListingController.class
        })
public class DemoErrors {
    @ExceptionHandler(SecurityException.class)
    ProblemDetail forbidden() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "当前身份无法操作这条记录。");
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail missing() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "找不到这条记录。");
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请检查填写的数量、金额或交易方案。");
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail conflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "状态、库存或方案已变化，请刷新后再试。");
    }
}
