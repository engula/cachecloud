package com.sohu.cache.cloud.common;

import com.sohu.cache.cloud.provider.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局异常处理器，将业务异常、参数校验异常与未知异常统一封装为 ApiResponse
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<List<String>>> handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        List<String> problems = new ArrayList<String>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            problems.add(error.getField() + ": " + error.getDefaultMessage());
        }
        return ResponseEntity.status(ErrorCode.INVALID_PARAM.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_PARAM, "参数校验失败: " + String.join("; ", problems), problems));
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<List<String>>> handleBindException(BindException ex) {
        List<String> problems = new ArrayList<String>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            problems.add(error.getField() + ": " + error.getDefaultMessage());
        }
        return ResponseEntity.status(ErrorCode.INVALID_PARAM.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_PARAM, "参数校验失败: " + String.join("; ", problems), problems));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<List<String>>> handleConstraintViolation(ConstraintViolationException ex) {
        List<String> problems = new ArrayList<String>();
        for (ConstraintViolation<?> violation : ex.getConstraintViolations()) {
            problems.add(violation.getPropertyPath() + ": " + violation.getMessage());
        }
        return ResponseEntity.status(ErrorCode.INVALID_PARAM.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_PARAM, "参数校验失败: " + String.join("; ", problems), problems));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotReadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(ErrorCode.INVALID_PARAM.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_PARAM, "请求体格式错误"));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> handleMissingOrBadParam(Exception ex) {
        return ResponseEntity.status(ErrorCode.INVALID_PARAM.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_PARAM, "请求参数无效: " + ex.getMessage()));
    }

    @ExceptionHandler(CpaException.class)
    public ResponseEntity<ApiResponse<Object>> handleCpaException(CpaException ex) {
        ErrorCode code = ex.getCode() == null ? ErrorCode.INTERNAL_ERROR : ex.getCode();
        return ResponseEntity.status(code.getHttpStatus())
                .body(ApiResponse.error(code, ex.getMessage(), ex.getData()));
    }

    @ExceptionHandler(ProviderException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleProviderException(ProviderException ex) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("providerCode", ex.getProviderCode());
        payload.put("providerErrorCode", ex.getProviderErrorCode());
        payload.put("providerMessage", ex.getProviderMessage());
        payload.put("providerRequestId", ex.getProviderRequestId());
        payload.put("throttling", ex.isThrottling());
        String msg = ex.getProviderMessage() == null ? "云厂商调用失败" : ex.getProviderMessage();
        return ResponseEntity.status(ErrorCode.PROVIDER_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.PROVIDER_ERROR, msg, payload));
    }

    @ExceptionHandler(AsyncRequestTimeoutException.class)
    public ResponseEntity<ApiResponse<Void>> handleAsyncTimeout(AsyncRequestTimeoutException ex) {
        String requestId = MDC.get(RequestIdFilter.MDC_REQUEST_ID);
        log.warn("异步长轮询请求超时兜底 requestId={}", requestId);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR, "异步请求等待超时，请重试"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {
        String requestId = MDC.get(RequestIdFilter.MDC_REQUEST_ID);
        log.error("未捕获异常 requestId={}", requestId, ex);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR, "服务内部错误"));
    }
}
