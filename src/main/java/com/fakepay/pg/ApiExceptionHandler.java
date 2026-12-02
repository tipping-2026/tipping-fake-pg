package com.fakepay.pg;

import com.fakepay.fault.NoResponseException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = {"com.fakepay.pg", "com.fakepay.admin"})
public class ApiExceptionHandler {

    /** 응답 없음 주입: 본문 없이 연결을 닫는다. */
    @ExceptionHandler(NoResponseException.class)
    public ResponseEntity<Void> noResponse() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Connection", "close").build();
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<Map<String, Object>> unauthorized(UnauthorizedException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("result", "FAIL");
        body.put("failCode", "INVALID_SIGNATURE");
        body.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
    }

    @ExceptionHandler({BadRequestException.class, IllegalArgumentException.class})
    public ResponseEntity<Map<String, Object>> badRequest(RuntimeException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("result", "FAIL");
        body.put("failCode", "BAD_REQUEST");
        body.put("message", e.getMessage());
        return ResponseEntity.badRequest().body(body);
    }
}
