package com.runisys.orbit.spacevisibility.api.space.catalog;

import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogException;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 仅新目录Controller使用完整错误合同；旧计算API的参数错误语义保持原处理器。 */
@RestControllerAdvice(assignableTypes = CatalogController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CatalogExceptionAdvice {
    @ExceptionHandler(CatalogException.class)
    public ResponseEntity<Map<String, Object>> catalog(CatalogException e) {
        return ResponseEntity.status(e.getHttpStatus()).body(CatalogHttpErrors.body(e));
    }

    @ExceptionHandler({
        IllegalArgumentException.class,
        org.springframework.web.bind.ServletRequestBindingException.class,
        // 缺失multipart必填file直接继承ServletException，也属于客户端绑定错误。
        org.springframework.web.multipart.support.MissingServletRequestPartException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
        org.springframework.http.converter.HttpMessageNotReadableException.class
    })
    public ResponseEntity<Map<String, Object>> parameter(Exception e) {
        return catalog(CatalogJson.invalid());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> unknown(Exception e) {
        return catalog(new CatalogException("INTERNAL_ERROR", "目录服务处理失败", 500));
    }
}
