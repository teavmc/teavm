/*
 *  Copyright 2026 teavmc contributors.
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
package org.teavm.backend.c.generate;

import org.teavm.ast.ArrayFromDataExpr;
import org.teavm.ast.Expr;
import org.teavm.ast.InvocationExpr;
import org.teavm.ast.NewArrayExpr;
import org.teavm.ast.NewExpr;
import org.teavm.ast.NewMultiArrayExpr;
import org.teavm.ast.QualificationExpr;
import org.teavm.ast.RecursiveVisitor;
import org.teavm.ast.SubscriptExpr;

/**
 * teavmc: what decides where an operand may run among the other operands of one C expression. Java evaluates
 * operands left to right; C leaves the order to the compiler.
 */
final class SideEffectFinder extends RecursiveVisitor {
    private final boolean memory;
    private boolean found;

    private SideEffectFinder(boolean memory) {
        this.memory = memory;
    }

    /** Whether the expression calls a method or allocates. */
    static boolean hasSideEffect(Expr expr) {
        return find(expr, false);
    }

    /**
     * Whether nothing evaluated after the expression can change its value: it calls nothing, allocates nothing and
     * reads no field or array element (constants, local variables and arithmetic on them).
     */
    static boolean isStable(Expr expr) {
        return !find(expr, true);
    }

    private static boolean find(Expr expr, boolean memory) {
        var finder = new SideEffectFinder(memory);
        expr.acceptVisitor(finder);
        return finder.found;
    }

    @Override
    public void visit(InvocationExpr expr) {
        found = true;
    }

    @Override
    public void visit(NewExpr expr) {
        found = true;
    }

    @Override
    public void visit(NewArrayExpr expr) {
        found = true;
    }

    @Override
    public void visit(NewMultiArrayExpr expr) {
        found = true;
    }

    @Override
    public void visit(ArrayFromDataExpr expr) {
        found = true;
    }

    @Override
    public void visit(QualificationExpr expr) {
        if (memory) {
            found = true;
        } else {
            super.visit(expr);
        }
    }

    @Override
    public void visit(SubscriptExpr expr) {
        if (memory) {
            found = true;
        } else {
            super.visit(expr);
        }
    }
}
