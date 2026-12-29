package com.shortdrama.controller;
import com.shortdrama.utils.R;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.shortdrama.service.SystemLogService;
import com.shortdrama.service.LogSanitizer;
import com.shortdrama.service.OfferLimitException;
import org.slf4j.MDC;
/**
 * 将控制器及服务层的已知异常转换为 HTTP 状态码和 R 格式的错误响应。
 * 安全过滤器中的 401/403 响应由 SecurityConfig 单独处理。
 */
@RestControllerAdvice
public class ApiErrors {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.PaymentFailureService paymentFailures;
    private final SystemLogService logs;
    public ApiErrors(SystemLogService logs){this.logs=logs;}
    private R body(int status,String message,Throwable error){
        try{if(paymentFailures!=null)paymentFailures.requestFailure(error);}catch(RuntimeException ignored){org.slf4j.LoggerFactory.getLogger(ApiErrors.class).warn("Payment diagnostic could not be persisted; original request error retained.");}
        logs.record(status>=500?"ERROR":"WARN","EXCEPTION","ApiErrors",message,error,status,0);
        return R.error(status,LogSanitizer.clean(message,1000)).put("traceId",MDC.get("traceId"));
    }
    /**
     * 保留业务异常携带的状态码和原因，例如短剧或剧集不存在时返回 404。
     */
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<R> status(ResponseStatusException e) {
        R response = body(e.getRawStatusCode(), e.getReason() == null ? "请求失败" : e.getReason(), e);
        if (e instanceof OfferLimitException) response.put("purchase_limit", ((OfferLimitException)e).getLimit());
        return ResponseEntity.status(e.getStatus()).body(response);
    }
    /**
     * 请求体未通过 Bean Validation 时返回 400，避免暴露字段绑定内部细节。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<R> validation(MethodArgumentNotValidException e) { return ResponseEntity.badRequest().body(body(400,"请求参数无效",e)); }
    /** 输入解析、缺失参数、上传大小分别返回可理解的原因，不把内部 SQL/堆栈发送到前台。 */
    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,org.springframework.web.bind.MissingServletRequestParameterException.class})
    ResponseEntity<R> parameter(Exception e){return ResponseEntity.badRequest().body(body(400,"请求参数缺失或格式不正确",e));}
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<R> tooLarge(Exception e){return ResponseEntity.status(413).body(body(413,"上传文件超过服务器允许大小",e));}
    /** 只读接口收到写请求时保留 405，避免误报为服务器故障。 */
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    ResponseEntity<R> methodNotAllowed(org.springframework.web.HttpRequestMethodNotSupportedException e){
        ResponseEntity.BodyBuilder response=ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
        if(e.getSupportedHttpMethods()!=null)response.allow(e.getSupportedHttpMethods().toArray(new HttpMethod[0]));
        return response.body(body(405,"此接口不支持该请求方式",e));
    }
    /** 未预期异常统一记录最深层原因和堆栈；保留异常传播前发生的事务回滚。 */
    @ExceptionHandler(Exception.class)
    ResponseEntity<R> unexpected(Exception e){return ResponseEntity.status(500).body(body(500,"服务器处理失败，请联系管理员并提供追踪编号",e));}
}
