package com.sohu.cache.cloud.common;

import com.sohu.cache.cloud.provider.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局异常处理器，将业务异常、参数校验异常与未知异常统一封装为 ApiResponse；
 * Spring 自身的 4xx 客户端异常保留其语义状态码（405/415/406/400/404），不落入兜底处理器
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

    /**
     * Spring 自身的 4xx 客户端异常：保留其语义状态码，不再落入兜底处理器被记为 500
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return clientError(HttpStatus.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED,
                "请求方法不被支持: " + ex.getMethod());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        return clientError(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                "不支持的请求媒体类型: " + ex.getContentType());
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotAcceptable(HttpMediaTypeNotAcceptableException ex) {
        return clientError(HttpStatus.NOT_ACCEPTABLE, ErrorCode.NOT_ACCEPTABLE,
                "没有可接受的响应媒体类型: " + ex.getSupportedMediaTypes());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingRequestHeader(MissingRequestHeaderException ex) {
        return clientError(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_PARAM,
                "缺少必要的请求头: " + ex.getHeaderName());
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingRequestPart(MissingServletRequestPartException ex) {
        return clientError(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_PARAM,
                "缺少必要的请求部件: " + ex.getRequestPartName());
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoHandlerFound(NoHandlerFoundException ex) {
        return clientError(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
                "接口不存在: " + ex.getRequestURL());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {
        String requestId = MDC.get(RequestIdFilter.MDC_REQUEST_ID);
        log.error("未捕获异常 requestId={}", requestId, ex);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR, "服务内部错误"));
    }

    /**
     * 客户端错误统一返回 JSON 信封：预设内容类型，避免 Accept 头不匹配时响应体无法写出
     */
    private ResponseEntity<ApiResponse<Void>> clientError(HttpStatus status, ErrorCode code, String message) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.error(code, message));
    }
}
