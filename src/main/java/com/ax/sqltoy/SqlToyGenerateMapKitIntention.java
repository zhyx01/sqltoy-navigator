package com.ax.sqltoy;

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDeclarationStatement;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 在已解析出 SQL 预览、且 SQL 声明了命名参数的 Java sqlId 上生成 MapKit 参数对象。
 * 弹窗勾选参数后插入局部变量；若 sqlId 是方法调用的第一个参数，再接到第二参。
 *
 * @author ax
 * @date 2026-12-05
 */
public final class SqlToyGenerateMapKitIntention extends PsiElementBaseIntentionAction {

    private static final String MAP_KIT_FQN = "org.sagacity.sqltoy.model.MapKit";

    @Override
    public @NotNull String getText() {
        return "生成 MapKit 参数…";
    }

    @Override
    public @NotNull String getFamilyName() {
        return "SqlToy MapKit";
    }

    /**
     * SQL 预览已经能出现时，是否还能生成参数对象：SQL 声明了命名参数，且字面量位于方法体内。
     *
     * @param literal sqlId 字面量
     * @param sqlText 预览用的 SQL 纯文本
     * @return 可以生成时返回 true
     */
    static boolean canGenerate(@NotNull PsiLiteralExpression literal, @NotNull String sqlText) {
        return findInsertAnchor(literal) != null
                && !SqlToySqlParameterExtractor.extractParameterNames(sqlText).isEmpty();
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        Context context = resolveContext(element);
        return context != null && !context.parameterNames().isEmpty();
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        generateFromElement(project, element);
    }

    /**
     * 从给定 PSI（通常为 sqlId 字面量或其内部 token）弹窗生成 MapKit。
     *
     * @param project 当前项目
     * @param element 锚点 PSI
     * @return 成功写入，或用户取消对话框时返回 true；sqlId 不可用或写入失败时返回 false
     */
    static boolean generateFromElement(@NotNull Project project, @NotNull PsiElement element) {
        // 从 tooltip / EDT 回调进入时未必已在 read-action 中，PSI 解析必须包一层。
        PreparedGeneration prepared = ReadAction.compute(() -> {
            if (!element.isValid()) {
                return null;
            }
            Context context = resolveContext(element);
            if (context == null || context.parameterNames().isEmpty()) {
                return null;
            }
            SmartPointerManager pointerManager = SmartPointerManager.getInstance(project);
            return new PreparedGeneration(
                    pointerManager.createSmartPsiElementPointer(context.literal()),
                    List.copyOf(context.parameterNames())
            );
        });
        if (prepared == null) {
            return false;
        }

        SqlToyMapKitParamDialog dialog = new SqlToyMapKitParamDialog(project, prepared.parameterNames());
        if (!dialog.showAndGet()) {
            // 用户取消不是失败，避免预览入口弹出「无法生成」提示。
            return true;
        }

        List<String> selected = dialog.getSelectedParameterNames();
        if (selected.isEmpty()) {
            return false;
        }

        boolean[] inserted = {false};
        WriteCommandAction.runWriteCommandAction(project, "SqlToy MapKit", null, () -> {
            PsiLiteralExpression literal = prepared.literalPointer().getElement();
            if (literal == null || !literal.isValid()) {
                return;
            }
            inserted[0] = insertMapKit(project, new Context(literal, prepared.parameterNames()), selected);
        });
        return inserted[0];
    }

    @Override
    public boolean startInWriteAction() {
        // 需要先弹对话框，不能在 write action 里阻塞 UI。
        return false;
    }

    /**
     * 解析光标处 sqlId：能悬浮出 SQL 且声明了命名参数，并且位于可插入语句的代码块中。
     *
     * @param element 光标 PSI
     * @return 上下文；不可用时 null
     */
    private static Context resolveContext(@NotNull PsiElement element) {
        PsiLiteralExpression literal = SqlToyJavaSqlIdResolver.getSqlIdLiteral(element);
        if (literal == null && element instanceof PsiLiteralExpression candidate) {
            if (SqlToyJavaSqlIdResolver.getSqlId(candidate) != null) {
                literal = candidate;
            }
        }
        if (literal == null && element.getParent() instanceof PsiLiteralExpression parentLiteral) {
            if (SqlToyJavaSqlIdResolver.getSqlId(parentLiteral) != null) {
                literal = parentLiteral;
            }
        }
        if (literal == null) {
            return null;
        }

        String sqlId = SqlToyJavaSqlIdResolver.getSqlId(literal);
        if (sqlId == null) {
            return null;
        }

        if (findInsertAnchor(literal) == null) {
            return null;
        }

        List<SqlToySqlIdXmlResolver.SqlIdTarget> targets =
                SqlToySqlIdXmlResolver.findDialectTargets(element.getProject(), sqlId);
        if (targets.isEmpty()) {
            return null;
        }

        SqlToySqlIdXmlResolver.SqlIdTarget target = targets.get(0);
        Map<String, String> cacheArgAliases = Map.of();
        XmlTag sqlTag = SqlToySqlIdXmlResolver.getSqlTag(target);
        if (sqlTag != null) {
            cacheArgAliases = SqlToySqlIdXmlResolver.collectCacheArgAliases(sqlTag);
        }

        // cache-arg：SQL 用 alias-name（如 :staffIds），MapKit 入参用 param（如 staffName）。
        List<String> parameterNames = SqlToySqlParameterExtractor.extractMapKitParameterNames(
                target.sqlText(),
                cacheArgAliases
        );
        if (parameterNames.isEmpty()) {
            return null;
        }

        return new Context(literal, parameterNames);
    }

    /**
     * 插入 MapKit 声明。sqlId 若是某个方法调用的第一个参数，再把第二参接到该变量。
     *
     * @param project  当前项目
     * @param context  sqlId 上下文
     * @param selected 用户勾选的参数名
     * @return 成功插入声明时返回 true
     */
    private static boolean insertMapKit(
            @NotNull Project project,
            @NotNull Context context,
            @NotNull List<String> selected
    ) {
        PsiLiteralExpression literal = context.literal();
        if (!literal.isValid()) {
            return false;
        }

        PsiStatement hostStatement = findInsertAnchor(literal);
        if (hostStatement == null || !(hostStatement.getParent() instanceof PsiCodeBlock codeBlock)) {
            return false;
        }

        String varName = allocateVariableName(codeBlock);
        PsiElementFactory factory = JavaPsiFacade.getElementFactory(project);
        String statementText = buildMapKitStatement(varName, selected);
        PsiStatement mapKitStatement = factory.createStatementFromText(statementText, hostStatement);
        PsiElement inserted = codeBlock.addBefore(mapKitStatement, hostStatement);
        JavaCodeStyleManager.getInstance(project).shortenClassReferences(inserted);

        PsiMethodCallExpression methodCall = findFirstArgumentMethodCall(literal);
        if (methodCall != null) {
            wireSecondArgument(factory, methodCall, varName);
        }
        return true;
    }

    /**
     * 找到可在其前插入局部变量的语句：语句本身必须直接位于代码块中。
     *
     * @param element 起点 PSI
     * @return 插入锚点；字段、注解等无法插入时返回 null
     */
    private static @Nullable PsiStatement findInsertAnchor(@NotNull PsiElement element) {
        PsiStatement statement = PsiTreeUtil.getParentOfType(element, PsiStatement.class);
        if (statement == null || !(statement.getParent() instanceof PsiCodeBlock)) {
            return null;
        }
        return statement;
    }

    /**
     * 若表达式是任意方法调用的第一个参数，返回该方法调用。
     * <p>
     * 不限制方法名：SQL 预览能出现就说明这是 sqlId，参数对象可以接到第二参。
     *
     * @param expression sqlId 表达式
     * @return 所属方法调用；不是首参时返回 null
     */
    private static @Nullable PsiMethodCallExpression findFirstArgumentMethodCall(@NotNull PsiExpression expression) {
        if (!(expression.getParent() instanceof PsiExpressionList expressionList)) {
            return null;
        }
        if (!(expressionList.getParent() instanceof PsiMethodCallExpression methodCall)) {
            return null;
        }
        PsiExpression[] expressions = expressionList.getExpressions();
        if (expressions.length == 0 || expressions[0] != expression) {
            return null;
        }
        return methodCall;
    }

    /**
     * 将方法调用第二参设置为生成的变量；缺失则追加，复杂表达式则跳过。
     *
     * @param factory    PSI 工厂
     * @param methodCall 以 sqlId 为第一参数的方法调用
     * @param varName    变量名
     */
    private static void wireSecondArgument(
            @NotNull PsiElementFactory factory,
            @NotNull PsiMethodCallExpression methodCall,
            @NotNull String varName
    ) {
        PsiExpressionList argumentList = methodCall.getArgumentList();
        PsiExpression[] args = argumentList.getExpressions();
        PsiExpression varExpression = factory.createExpressionFromText(varName, methodCall);

        if (args.length == 1) {
            argumentList.add(varExpression);
            return;
        }

        if (args.length >= 2) {
            PsiExpression second = args[1];
            if (second instanceof PsiReferenceExpression || second instanceof PsiLiteralExpression) {
                second.replace(varExpression);
            }
        }
    }

    /**
     * 构建 MapKit 赋值语句文本（使用 FQN，随后 shorten）。
     *
     * @param varName    变量名
     * @param paramNames 参数名
     * @return Java 语句文本
     */
    private static @NotNull String buildMapKitStatement(
            @NotNull String varName,
            @NotNull List<String> paramNames
    ) {
        String keys = paramNames.stream()
                .map(name -> "\"" + name + "\"")
                .collect(Collectors.joining(", "));
        String values = paramNames.stream()
                .map(name -> "null /* " + name + " */")
                .collect(Collectors.joining(", "));
        return "final var " + varName + " = " + MAP_KIT_FQN + ".keys(" + keys + ")"
                + ".values(" + values + ");";
    }

    /**
     * 在代码块内分配不冲突的 {@code params} 变量名。
     *
     * @param codeBlock 宿主代码块
     * @return 可用变量名
     */
    private static @NotNull String allocateVariableName(@NotNull PsiCodeBlock codeBlock) {
        Set<String> declared = new HashSet<>();
        for (PsiDeclarationStatement declaration :
                PsiTreeUtil.findChildrenOfType(codeBlock, PsiDeclarationStatement.class)) {
            for (PsiElement element : declaration.getDeclaredElements()) {
                if (element instanceof PsiLocalVariable variable) {
                    declared.add(variable.getName());
                }
            }
        }

        if (!declared.contains("params")) {
            return "params";
        }
        int index = 2;
        while (declared.contains("params" + index)) {
            index++;
        }
        return "params" + index;
    }

    /**
     * Intention 解析结果。
     *
     * @param literal        sqlId 字面量
     * @param parameterNames SQL 中的全部命名参数
     */
    private record Context(
            @NotNull PsiLiteralExpression literal,
            @NotNull List<String> parameterNames
    ) {
    }

    /**
     * 弹窗前在 read-action 中固化的生成上下文（SmartPointer 跨对话框存活）。
     *
     * @param literalPointer sqlId 字面量指针
     * @param parameterNames SQL 命名参数
     */
    private record PreparedGeneration(
            @NotNull SmartPsiElementPointer<PsiLiteralExpression> literalPointer,
            @NotNull List<String> parameterNames
    ) {
    }
}
