package com.example.api.exception;

import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.controller.admin.AdminKnowledgeController;
import com.example.api.utils.ResultTemplate;

@RestControllerAdvice(assignableTypes=AdminKnowledgeController.class)
public class KnowledgeExceptionHandler {
    @ExceptionHandler({ValidateFailedException.class, MethodArgumentNotValidException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ResultTemplate invalid(Exception error) {
        return failure(error instanceof ValidateFailedException ? error.getMessage() : "请检查标题、来源、文本和切片参数");
    }
    @ExceptionHandler(TradeFailedException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ResultTemplate conflict(TradeFailedException error) { return failure(error.getMessage()); }
    @ExceptionHandler(IOException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ResultTemplate storage(IOException error) { return failure("原文件服务暂不可用，请稍后重试"); }
    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<ResultTemplate> missing(ResponseStatusException error) {
        return org.springframework.http.ResponseEntity.status(error.getStatusCode()).body(failure(error.getReason()));
    }
    private ResultTemplate failure(String message) {
        ResultTemplate result = new ResultTemplate(); result.setStatus(false); return result.putPayload("message", message);
    }
}
