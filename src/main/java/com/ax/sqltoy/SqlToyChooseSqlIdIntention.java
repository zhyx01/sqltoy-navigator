package com.ax.sqltoy;

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiJavaToken;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 在高置信 sqlId 字面量上弹出可搜索列表，选取后替换字符串。
 * <p>
 * 触发位置：DAO 白名单方法首参，或变量 / 形参名（忽略大小写）包含 {@code SqlId}。
 *
 * @author ax
 * @date 2026-12-05
 */
public final class SqlToyChooseSqlIdIntention extends PsiElementBaseIntentionAction {

    /**
     * 返回意图操作展示名称。
     *
     * @return 意图操作名称
     */
    @Override
    public @NotNull String getText() {
        return "选择 SqlToy sqlId…";
    }

    /**
     * 返回意图操作所属分类名称。
     *
     * @return 意图操作家族名称
     */
    @Override
    public @NotNull String getFamilyName() {
        return "SqlToy sqlId";
    }

    /**
     * 判断当前光标处是否可触发 sqlId 选择弹窗。
     *
     * @param project 当前项目
     * @param editor  当前编辑器
     * @param element 光标处的 PSI 元素
     * @return 可触发时返回 true
     */
    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        return Objects.nonNull(resolveLiteral(element));
    }

    /**
     * 弹出可搜索列表供用户选择 sqlId，并将选中的值写入当前字符串字面量。
     *
     * @param project 当前项目
     * @param editor  当前编辑器
     * @param element 光标处的 PSI 元素
     */
    @Override
    public void invoke(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        Prepared prepared = ApplicationManager.getApplication().runReadAction((Computable<Prepared>) () -> {
            PsiLiteralExpression literal = resolveLiteral(element);
            if (Objects.isNull(literal) || !literal.isValid()) {
                return null;
            }
            List<SqlToySqlIdXmlResolver.SqlIdTarget> targets =
                    SqlToySqlIdXmlResolver.findAllTargets(project);
            if (targets.isEmpty()) {
                return null;
            }
            // 仅向 UI 传递纯文本候选项，避免跨 ReadAction 和模态弹窗持有 PSI 引用。
            List<SqlToySqlIdChooserDialog.SqlIdOption> options = targets.stream()
                    .map(target -> new SqlToySqlIdChooserDialog.SqlIdOption(target.sqlId(), target.fileName()))
                    .distinct()
                    .sorted(Comparator
                            .comparing(SqlToySqlIdChooserDialog.SqlIdOption::sqlId, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(SqlToySqlIdChooserDialog.SqlIdOption::sqlId)
                            .thenComparing(SqlToySqlIdChooserDialog.SqlIdOption::fileName, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(SqlToySqlIdChooserDialog.SqlIdOption::fileName))
                    .toList();
            String current = "";
            Object value = literal.getValue();
            if (value instanceof String text) {
                current = text;
            }
            return new Prepared(
                    SmartPointerManager.getInstance(project).createSmartPsiElementPointer(literal),
                    options,
                    current
            );
        });
        if (Objects.isNull(prepared)) {
            return;
        }

        SqlToySqlIdChooserDialog dialog = new SqlToySqlIdChooserDialog(
                project,
                prepared.options(),
                prepared.currentSqlId()
        );
        if (!dialog.showAndGet()) {
            return;
        }

        String selected = dialog.getSelectedSqlId();
        if (Objects.isNull(selected) || selected.isEmpty()) {
            return;
        }

        WriteCommandAction.runWriteCommandAction(project, getFamilyName(), null, () -> {
            PsiLiteralExpression literal = prepared.literalPointer().getElement();
            if (Objects.isNull(literal) || !literal.isValid()) {
                return;
            }
            PsiElementFactory factory = JavaPsiFacade.getElementFactory(project);
            PsiExpression replacement = factory.createExpressionFromText(
                    "\"" + escapeJavaString(selected) + "\"",
                    literal
            );
            literal.replace(replacement);
        });
    }

    /**
     * 声明本意图操作不在写动作内启动，避免模态对话框阻塞写锁。
     *
     * @return 固定返回 false
     */
    @Override
    public boolean startInWriteAction() {
        return false;
    }

    /**
     * 解析可选取的 sqlId 字符串字面量。
     *
     * @param element 光标 PSI
     * @return 字面量；不可用时 null
     */
    private static @Nullable PsiLiteralExpression resolveLiteral(@NotNull PsiElement element) {
        PsiLiteralExpression literal = null;
        if (element instanceof PsiJavaToken && element.getParent() instanceof PsiLiteralExpression parent) {
            literal = parent;
        } else if (element instanceof PsiLiteralExpression candidate) {
            literal = candidate;
        } else if (element.getParent() instanceof PsiLiteralExpression parent) {
            literal = parent;
        }
        if (Objects.isNull(literal)) {
            return null;
        }
        Object value = literal.getValue();
        if (!(value instanceof String)) {
            return null;
        }
        if (!SqlToyJavaSqlIdResolver.isChoosableSqlIdLiteral(literal)) {
            return null;
        }
        return literal;
    }

    /**
     * 转义写入 Java 字符串字面量的内容。
     *
     * @param value 原始 sqlId
     * @return 转义后的内容（不含两侧引号）
     */
    private static @NotNull String escapeJavaString(@NotNull String value) {
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    /**
     * 弹窗前在 read-action 中固化的选择上下文。
     *
     * @param literalPointer 目标 sqlId 字面量智能指针
     * @param options        排序后的纯文本 sqlId 候选项列表
     * @param currentSqlId   字面量当前文本值
     */
    private record Prepared(
            @NotNull SmartPsiElementPointer<PsiLiteralExpression> literalPointer,
            @NotNull List<SqlToySqlIdChooserDialog.SqlIdOption> options,
            @NotNull String currentSqlId
    ) {
    }
}
