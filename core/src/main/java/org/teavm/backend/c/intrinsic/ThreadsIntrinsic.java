/*
 *  Copyright 2026 jarrunner contributors.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.teavm.backend.c.intrinsic;

import org.teavm.ast.ConstantExpr;
import org.teavm.ast.InvocationExpr;
import org.teavm.model.FieldReference;
import org.teavm.model.MethodReference;
import org.teavm.runtime.Threads;

public class ThreadsIntrinsic implements Intrinsic {
    @Override
    public boolean canHandle(MethodReference method) {
        return method.getClassName().equals(Threads.class.getName())
                && (method.getName().equals("fieldAddress") || method.getName().equals("staticFieldAddress"));
    }

    @Override
    public void apply(IntrinsicContext context, InvocationExpr invocation) {
        if (invocation.getMethod().getName().equals("staticFieldAddress")) {
            var className = (String) ((ConstantExpr) invocation.getArguments().get(0)).getValue();
            var fieldName = (String) ((ConstantExpr) invocation.getArguments().get(1)).getValue();
            context.includes().includeClass(className);
            context.writer().print("((void*) &").print(context.names().forStaticField(
                    new FieldReference(className, fieldName))).print(")");
            return;
        }
        var className = (String) ((ConstantExpr) invocation.getArguments().get(1)).getValue();
        var fieldName = (String) ((ConstantExpr) invocation.getArguments().get(2)).getValue();
        var field = new FieldReference(className, fieldName);
        context.includes().includeClass(className);
        context.writer().print("((void*) &TEAVM_FIELD(");
        context.emit(invocation.getArguments().get(0));
        context.writer().print(", ").print(context.names().forClass(className)).print(", ")
                .print(context.names().forMemberField(field)).print("))");
    }
}
