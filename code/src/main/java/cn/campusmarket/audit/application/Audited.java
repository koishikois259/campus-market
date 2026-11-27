package cn.campusmarket.audit.application;

import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a transactional business entry point that belongs in the operation log. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {
    Action value();

    Subject subject();

    /** Automatic calls have no actor argument. */
    boolean system() default false;

    /** Optional index of the explicit business reason. */
    int reason() default -1;
}
