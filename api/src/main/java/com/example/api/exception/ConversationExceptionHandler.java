package com.example.api.exception;

import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.controller.ConversationController;
import com.example.api.controller.ConversationInternalController;
import com.example.api.utils.ResultTemplate;

@RestControllerAdvice(assignableTypes={ConversationController.class,ConversationInternalController.class})
public class ConversationExceptionHandler {
    @ExceptionHandler({ValidateFailedException.class,MethodArgumentNotValidException.class})
    public ResponseEntity<ResultTemplate> invalid(Exception error) { return result(400,error instanceof ValidateFailedException?error.getMessage():"会话请求格式无效"); }
    @ExceptionHandler(TradeFailedException.class)
    public ResponseEntity<ResultTemplate> conflict(TradeFailedException error) { return result(409,error.getMessage()); }
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ResultTemplate> status(ResponseStatusException error) { return result(error.getStatusCode().value(),error.getReason()); }
    private ResponseEntity<ResultTemplate> result(int code,String message) {
        ResultTemplate r=new ResultTemplate(); r.setStatus(false); return ResponseEntity.status(code).body(r.putPayload("message",message));
    }
}
