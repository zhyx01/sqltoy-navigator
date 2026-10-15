package com.ax.sqltoy;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.DumbService;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.XmlElementVisitor;
import com.intellij.psi.xml.XmlText;
import org.jetbrains.annotations.NotNull;

/**
 * 把 XML 中 {@code @include("sqlId")} 指向不存在定义的 SqlToy sqlId 标为错误。
 * <p>
 * 判定复用 {@link SqlToySqlIncludeParser} 与 include 跳转所用的同一套精确查找，
 * 保证「报错范围」与「可跳转范围」始终一致。未被解析的 include 不再由
 * {@link SqlToyXmlSqlAnnotator} 上色，避免错误高亮与普通高亮叠加。
 *
 * @author ax
 * @date 2026-10-15
 */
public final class SqlToyUnresolvedIncludeInspection extends LocalInspectionTool {

    /**
     * include 引用的解析器，与 annotator 共用同一份实现。
     */
    private final SqlToySqlIncludeParser includeParser = new SqlToySqlIncludeParser();

    /**
     * 检查 XML SQL 文本中的 include 引用是否可解析到定义。
     *
     * @param holder     问题收集器
     * @param isOnTheFly 是否运行于编辑时的即时检查
     * @return 遍历 XML 文本节点的访问器
     */
    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new XmlElementVisitor() {

            /**
             * 在 XML 文本节点上判定 include 引用的 sqlId 是否可解析。
             *
             * @param xmlText 当前访问的 XML 文本节点
             */
            @Override
            public void visitXmlText(@NotNull XmlText xmlText) {
                // 索引未就绪时解析结果必然为空，先短路，避免扫描期间全项目误报。
                if (DumbService.isDumb(xmlText.getProject())) {
                    return;
                }

                for (SqlToySqlInclude include : includeParser.findIncludes(xmlText)) {
                    if (!SqlToySqlIdXmlResolver.findTargets(xmlText.getProject(), include.sqlId()).isEmpty()) {
                        continue;
                    }

                    holder.registerProblem(
                            xmlText,
                            "Cannot resolve SqlToy sqlId '" + include.sqlId() + "' referenced by @include",
                            ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
                            include.sqlIdRangeInElement()
                    );
                }
            }
        };
    }
}
