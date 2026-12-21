package uk.gov.hmcts.reform.divsearch.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresService {
    Caller value();

    enum Caller {
        FRONTEND,
        CCD_DATA
    }
}
