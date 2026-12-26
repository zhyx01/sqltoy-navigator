package com.ax.sqltoy;

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.CommonClassNames;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiCatchSection;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassInitializer;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDeclarationStatement;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiEllipsisType;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiForStatement;
import com.intellij.psi.PsiForeachStatement;
import com.intellij.psi.PsiLambdaExpression;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiResourceList;
import com.intellij.psi.PsiResourceListElement;
import com.intellij.psi.PsiResourceVariable;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.PsiTryStatement;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeParameter;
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
import java.util.Objects;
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

    /**
     * SqlToy {@code MapKit} 类的全限定名。
     */
    private static final String MAP_KIT_FQN = "org.sagacity.sqltoy.model.MapKit";

    /**
     * 返回意图操作展示名称。
     *
     * @return 意图操作名称
     */
    @Override
    public @NotNull String getText() {
        return "生成 MapKit 参数…";
    }

    /**
     * 返回意图操作所属分类名称。
     *
     * @return 意图操作家族名称
     */
    @Override
    public @NotNull String getFamilyName() {
        return "SqlToy MapKit";
    }

    /**
     * SQL 预览已经能出现时，是否还能生成参数对象：SQL 声明了命名参数，且字面量位于方法体内。
     *
     * @param literal sqlId 字面量
     * @param target  实际命中的 XML 定义目标（用于按定义方言提取命名参数）
     * @return 可以生成时返回 true
     */
    static boolean canGenerate(
            @NotNull PsiLiteralExpression literal,
            @NotNull SqlToySqlIdXmlResolver.SqlIdTarget target
    ) {
        return Objects.nonNull(findInsertAnchor(literal))
                && !SqlToySqlParameterExtractor.extractParameterNames(target.sqlText(), target.sqlId()).isEmpty();
    }

    /**
     * 判断当前光标处是否满足生成 MapKit 参数对象的条件。
     *
     * @param project 当前项目
     * @param editor  当前编辑器
     * @param element 光标处的 PSI 元素
     * @return 可生成时返回 true
     */
    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, @NotNull PsiElement element) {
        Context context = resolveContext(element);
        return Objects.nonNull(context) && !context.parameterNames().isEmpty();
    }

    /**
     * 执行意图操作，弹窗选参并生成 MapKit 声明。
     *
     * @param project 当前项目
     * @param editor  当前编辑器
     * @param element 光标处的 PSI 元素
     */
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
        PreparedGeneration prepared = ApplicationManager.getApplication().runReadAction((Computable<PreparedGeneration>) () -> {
            Context context = resolveContext(element);
            return context == null ? null : context.prepare();
        });
        return prepared != null && prepared.generate(project);
    }

    /**
     * 声明本意图操作不在写动作内启动，避免模态对话框阻塞写锁。
     *
     * @return 固定返回 false
     */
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
    static @Nullable Context resolveContext(@NotNull PsiElement element) {
        if (!element.isValid()) {
            return null;
        }
        PsiLiteralExpression literal = SqlToyJavaSqlIdResolver.getSqlIdLiteral(element);
        if (Objects.isNull(literal) && element instanceof PsiLiteralExpression candidate) {
            if (Objects.nonNull(SqlToyJavaSqlIdResolver.getSqlId(candidate))) {
                literal = candidate;
            }
        }
        if (Objects.isNull(literal) && element.getParent() instanceof PsiLiteralExpression parentLiteral) {
            if (Objects.nonNull(SqlToyJavaSqlIdResolver.getSqlId(parentLiteral))) {
                literal = parentLiteral;
            }
        }
        if (Objects.isNull(literal)) {
            return null;
        }

        String sqlId = SqlToyJavaSqlIdResolver.getSqlId(literal);
        if (Objects.isNull(sqlId)) {
            return null;
        }

        if (Objects.isNull(findInsertAnchor(literal))) {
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
        if (Objects.nonNull(sqlTag)) {
            cacheArgAliases = SqlToySqlIdXmlResolver.collectCacheArgAliases(sqlTag);
        }

        // cache-arg：SQL 用 alias-name（如 :staffIds），MapKit 入参用 param（如 staffName）。
        List<String> parameterNames = SqlToySqlParameterExtractor.extractMapKitParameterNames(
                target.sqlText(),
                cacheArgAliases,
                target.sqlId()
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
        if (Objects.isNull(hostStatement) || !(hostStatement.getParent() instanceof PsiCodeBlock codeBlock)) {
            return false;
        }

        String varName = allocateVariableName(codeBlock);
        PsiElementFactory factory = JavaPsiFacade.getElementFactory(project);
        String statementText = buildMapKitStatement(varName, selected);
        PsiStatement mapKitStatement = factory.createStatementFromText(statementText, hostStatement);
        PsiElement inserted = codeBlock.addBefore(mapKitStatement, hostStatement);
        JavaCodeStyleManager.getInstance(project).shortenClassReferences(inserted);

        PsiMethodCallExpression methodCall = findFirstArgumentMethodCall(literal);
        if (Objects.nonNull(methodCall)) {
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
        if (Objects.isNull(statement) || !(statement.getParent() instanceof PsiCodeBlock)) {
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
     * 将方法调用第二参设置为生成的变量：
     * <ul>
     *     <li>仅有 1 个实参时，若方法暂未解析或存在可接收 {@code Map}/{@code Object} 作为第二参的重载，则追加变量；</li>
     *     <li>已有第 2 个实参时，仅当其为 {@code null} 字面量且对应形参可接收 {@code Map}/{@code Object} 时替换；</li>
     *     <li>其余情况（如已有非空变量、普通字面量、Class 对象或形参类型不兼容）保持原实参不变，避免误覆盖。</li>
     * </ul>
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
            if (canAppendSecondMapArgument(methodCall)) {
                argumentList.add(varExpression);
            }
            return;
        }

        if (args.length >= 2) {
            PsiExpression second = args[1];
            if (isNullLiteral(second) && canReplaceSecondMapArgument(methodCall)) {
                second.replace(varExpression);
            }
        }
    }

    /**
     * 判断 1 参方法调用是否适合追加 {@code Map} 作为第二参。
     *
     * @param methodCall 方法调用
     * @return 未解析到单参方法或存在可接收 {@code Map} 的多参重载时返回 true
     */
    private static boolean canAppendSecondMapArgument(@NotNull PsiMethodCallExpression methodCall) {
        PsiMethod resolved = methodCall.resolveMethod();
        if (Objects.isNull(resolved)) {
            return true;
        }
        PsiClass containingClass = resolved.getContainingClass();
        if (Objects.isNull(containingClass)) {
            return true;
        }
        for (PsiMethod candidate : containingClass.findMethodsByName(resolved.getName(), true)) {
            PsiParameter[] parameters = candidate.getParameterList().getParameters();
            if (parameters.length >= 2 && isMapCompatibleParameter(parameters[1])) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断当前多参方法调用的第二形参是否可接收 {@code Map<String, Object>}。
     *
     * @param methodCall 方法调用
     * @return 方法暂未解析或第二形参类型兼容时返回 true
     */
    private static boolean canReplaceSecondMapArgument(@NotNull PsiMethodCallExpression methodCall) {
        PsiMethod resolved = methodCall.resolveMethod();
        if (Objects.isNull(resolved)) {
            return true;
        }
        PsiParameter[] parameters = resolved.getParameterList().getParameters();
        return parameters.length >= 2 && isMapCompatibleParameter(parameters[1]);
    }

    /**
     * 检查形参类型是否可以接收 {@code Map<String, Object>}（支持 {@code Map}、{@code Object} 及兼容泛型）。
     *
     * @param parameter 方法形参
     * @return 类型兼容时返回 true
     */
    private static boolean isMapCompatibleParameter(@NotNull PsiParameter parameter) {
        PsiType type = parameter.getType();
        if (type instanceof PsiEllipsisType ellipsisType) {
            type = ellipsisType.getComponentType();
        }
        return isMapCompatibleType(type);
    }

    /**
     * 检查目标类型是否可接收 {@code Map<String, Object>}。
     *
     * @param type 目标类型
     * @return 兼容时返回 true
     */
    private static boolean isMapCompatibleType(@NotNull PsiType type) {
        if (!(type instanceof PsiClassType classType)) {
            return false;
        }
        PsiClass resolved = classType.resolve();
        if (Objects.isNull(resolved)) {
            return true;
        }
        if (resolved instanceof PsiTypeParameter typeParameter) {
            PsiClassType[] bounds = typeParameter.getExtendsListTypes();
            if (bounds.length == 0) {
                return true;
            }
            for (PsiClassType bound : bounds) {
                if (!isMapCompatibleType(bound)) {
                    return false;
                }
            }
            return true;
        }
        String qualifiedName = resolved.getQualifiedName();
        return CommonClassNames.JAVA_LANG_OBJECT.equals(qualifiedName)
                || CommonClassNames.JAVA_UTIL_MAP.equals(qualifiedName);
    }

    /**
     * 判断表达式是否为 {@code null} 字面量。
     *
     * @param expression 待检查表达式
     * @return 为 {@code null} 字面量时返回 true
     */
    private static boolean isNullLiteral(@NotNull PsiExpression expression) {
        return expression instanceof PsiLiteralExpression literal
                && "null".equals(literal.getText())
                && Objects.isNull(literal.getValue());
    }

    /**
     * 构建兼容 JDK 8+ 的 MapKit 赋值语句文本（使用 FQN，随后 shorten）。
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
                .map(name -> "\"" + escapeJavaString(name) + "\"")
                .collect(Collectors.joining(", "));
        String values = paramNames.stream()
                .map(name -> "null /* " + sanitizeBlockComment(name) + " */")
                .collect(Collectors.joining(", "));
        return CommonClassNames.JAVA_UTIL_MAP + "<String, Object> " + varName + " = "
                + MAP_KIT_FQN + ".keys(" + keys + ").values(" + values + ");";
    }

    /**
     * 转义写入 Java 字符串字面量的参数名内容。
     *
     * @param value 原始参数名
     * @return 转义后的文本（不含两侧引号）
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
     * 清理块注释中的闭合序列，避免破坏生成的参数占位注释语法。
     *
     * @param value 原始参数名
     * @return 可安全放入块注释的文本
     */
    private static @NotNull String sanitizeBlockComment(@NotNull String value) {
        return value.replace("*/", "* /");
    }

    /**
     * 在当前作用域内分配不与形参、外层变量及嵌套块局部变量冲突的 {@code params} 变量名。
     *
     * @param codeBlock 宿主代码块
     * @return 可用变量名
     */
    private static @NotNull String allocateVariableName(@NotNull PsiCodeBlock codeBlock) {
        Set<String> declared = new HashSet<>();
        collectVariablesInScope(codeBlock, declared);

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
     * 收集当前代码块内（含嵌套块）及所有外层可见作用域中的已声明变量名。
     *
     * @param codeBlock 宿主代码块
     * @param declared  已占用变量名集合
     */
    private static void collectVariablesInScope(@NotNull PsiCodeBlock codeBlock, @NotNull Set<String> declared) {
        for (PsiLocalVariable variable : PsiTreeUtil.findChildrenOfType(codeBlock, PsiLocalVariable.class)) {
            declared.add(variable.getName());
        }

        PsiElement current = codeBlock.getParent();
        while (Objects.nonNull(current)) {
            if (current instanceof PsiCodeBlock outerBlock) {
                for (PsiStatement statement : outerBlock.getStatements()) {
                    if (statement instanceof PsiDeclarationStatement declaration) {
                        collectDeclaredLocalVariables(declaration, declared);
                    }
                }
            } else if (current instanceof PsiForStatement forStatement
                    && forStatement.getInitialization() instanceof PsiDeclarationStatement declaration) {
                collectDeclaredLocalVariables(declaration, declared);
            } else if (current instanceof PsiForeachStatement foreachStatement) {
                declared.add(foreachStatement.getIterationParameter().getName());
            } else if (current instanceof PsiTryStatement tryStatement) {
                PsiResourceList resourceList = tryStatement.getResourceList();
                if (Objects.nonNull(resourceList)) {
                    for (PsiResourceListElement resource : resourceList) {
                        if (resource instanceof PsiResourceVariable variable) {
                            declared.add(variable.getName());
                        }
                    }
                }
            } else if (current instanceof PsiCatchSection catchSection) {
                PsiParameter parameter = catchSection.getParameter();
                if (Objects.nonNull(parameter)) {
                    declared.add(parameter.getName());
                }
            } else if (current instanceof PsiLambdaExpression lambdaExpression) {
                for (PsiParameter parameter : lambdaExpression.getParameterList().getParameters()) {
                    declared.add(parameter.getName());
                }
            } else if (current instanceof PsiMethod method) {
                for (PsiParameter parameter : method.getParameterList().getParameters()) {
                    declared.add(parameter.getName());
                }
                break;
            } else if (current instanceof PsiClassInitializer || current instanceof PsiClass) {
                break;
            }
            current = current.getParent();
        }
    }

    /**
     * 收集单条声明语句中的局部变量名。
     *
     * @param declaration 变量声明语句
     * @param declared    已占用变量名集合
     */
    private static void collectDeclaredLocalVariables(
            @NotNull PsiDeclarationStatement declaration,
            @NotNull Set<String> declared
    ) {
        for (PsiElement element : declaration.getDeclaredElements()) {
            if (element instanceof PsiLocalVariable variable) {
                declared.add(variable.getName());
            }
        }
    }

    /**
     * Intention 解析结果。
     *
     * @param literal        sqlId 字面量
     * @param parameterNames SQL 中的全部命名参数
     */
    record Context(
            @NotNull PsiLiteralExpression literal,
            @NotNull List<String> parameterNames
    ) {
        // 只让智能指针和不可变参数列表跨越读操作和选参对话框。
        @NotNull PreparedGeneration prepare() {
            return new PreparedGeneration(
                    SmartPointerManager.getInstance(literal.getProject()).createSmartPsiElementPointer(literal),
                    List.copyOf(parameterNames)
            );
        }
    }

    /**
     * 弹窗前在 read-action 中固化的生成上下文（SmartPointer 跨对话框存活）。
     *
     * @param literalPointer sqlId 字面量指针
     * @param parameterNames SQL 命名参数
     */
    record PreparedGeneration(
            @NotNull SmartPsiElementPointer<PsiLiteralExpression> literalPointer,
            @NotNull List<String> parameterNames
    ) {
        boolean generate(@NotNull Project project) {
            SqlToyMapKitParamDialog dialog = new SqlToyMapKitParamDialog(project, parameterNames);
            if (!dialog.showAndGet()) {
                // 用户取消不是失败，避免预览入口弹出「无法生成」提示。
                return true;
            }
            List<String> selected = dialog.getSelectedParameterNames();
            if (selected.isEmpty() || project.isDisposed()) {
                return false;
            }

            boolean[] inserted = {false};
            WriteCommandAction.runWriteCommandAction(project, "SqlToy MapKit", null, () -> {
                PsiLiteralExpression literal = literalPointer.getElement();
                if (literal != null && literal.isValid()) {
                    inserted[0] = insertMapKit(project, new Context(literal, parameterNames), selected);
                }
            });
            return inserted[0];
        }
    }
}
