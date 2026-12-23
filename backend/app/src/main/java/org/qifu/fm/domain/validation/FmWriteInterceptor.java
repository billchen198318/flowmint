package org.qifu.fm.domain.validation;

import java.util.Map;

import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;

/** Validate before the shared mapper write, including jobs and imports that bypass controllers. */
@Intercepts(@Signature(type = Executor.class, method = "update",
        args = { MappedStatement.class, Object.class }))
public final class FmWriteInterceptor implements Interceptor {
    private static final String PREFIX = "org.qifu.fm.mapper.";

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        var statement = (MappedStatement) invocation.getArgs()[0];
        var command = statement.getSqlCommandType();
        if (statement.getId().startsWith(PREFIX)
                && (command == SqlCommandType.INSERT || command == SqlCommandType.UPDATE)) {
            Object parameter = invocation.getArgs()[1];
            if (parameter instanceof Map<?, ?> params) {
                FmWriteValidation.validateCommand(statement.getId().substring(PREFIX.length()), params);
            } else {
                var executor = (Executor) invocation.getTarget();
                FmWriteValidation.validate(parameter, command == SqlCommandType.INSERT,
                        () -> executor.getTransaction().getConnection());
            }
        }
        return invocation.proceed();
    }
}
