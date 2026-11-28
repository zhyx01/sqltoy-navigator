package com.ax.sqltoy;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.DumbService;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiLiteralExpression;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * 把 Java 代码中指向不存在 XML 定义的 SqlToy sqlId 标为错误。
 * <p>
 * 只在「SqlToy DAO 方法首参字面量」这一高置信位置报错，例如
 * {@code findByMap("sql_id", ...)}。其它位置的候选字符串仍由
 * {@link SqlToySqlIdAnnotator} 置灰而不报错：SqlToy sqlId 没有语法载体，
 * 判定过宽会把 {@code "UTF-8"} 这类普通字符串全部标红。
 * <p>
 * 高置信判定复用 {@link SqlToyJavaSqlIdResolver#isFirstSqlIdArgument}，
 * 因此调整该方法名集合会同时改变本检查的报错范围。
 *
 * @author ax
 * @date 2026-10-15
 */
public final class SqlToyUnresolvedSqlIdInspection extends LocalInspectionTool {

    /**
     * 检查 Java 字符串字面量是否为未定义的 SqlToy sqlId。
     *
     * @param holder     问题收集器
     * @param isOnTheFly 是否运行于编辑时的即时检查
     * @return 遍历 Java 字面量的访问器
     */
    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {

            /**
             * 在字面量上判定 sqlId 是否可解析到 XML 定义。
             *
             * @param expression 当前访问的 Java 字面量表达式
             */
            @Override
            public void visitLiteralExpression(@NotNull PsiLiteralExpression expression) {
                // 索引未就绪时解析结果必然为空，先短路，避免扫描期间全项目误报。
                if (DumbService.isDumb(expression.getProject())) {
                    return;
                }

                String sqlId = SqlToyJavaSqlIdResolver.getSqlId(expression);
                if (Objects.isNull(sqlId)) {
                    return;
                }

                // 只保留高置信位置，其余候选字符串交给 annotator 置灰。
                if (!SqlToyJavaSqlIdResolver.isFirstSqlIdArgument(expression)) {
                    return;
                }

                if (!SqlToySqlIdXmlResolver.findDialectTargets(expression.getProject(), sqlId).isEmpty()) {
                    return;
                }

                holder.registerProblem(
                        expression,
                        "Cannot resolve SqlToy sqlId '" + sqlId + "' in XML",
                        ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
                        SqlToyJavaSqlIdResolver.getStringContentRange(expression)
                );
            }
        };
    }
}
