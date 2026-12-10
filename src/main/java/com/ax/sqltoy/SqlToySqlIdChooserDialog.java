package com.ax.sqltoy;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 可搜索的 SqlToy sqlId 单选对话框。
 *
 * @author ax
 * @date 2026-12-05
 */
final class SqlToySqlIdChooserDialog extends DialogWrapper {

    /**
     * 项目内全部可选的纯文本 sqlId 候选列表（不持有 PSI 引用）。
     */
    private final List<SqlIdOption> allOptions;

    /**
     * 当前过滤结果对应的列表模型。
     */
    private final DefaultListModel<SqlIdOption> listModel = new DefaultListModel<>();

    /**
     * sqlId 候选展示列表组件。
     */
    private final JBList<SqlIdOption> list = new JBList<>(listModel);

    /**
     * 关键字过滤输入框。
     */
    private final JBTextField filterField = new JBTextField();

    /**
     * 创建可搜索的 SqlToy sqlId 单选对话框。
     *
     * @param project       当前项目
     * @param options       全部纯文本 sqlId 候选项
     * @param initialFilter 初始过滤前缀（可为当前字面量内容）
     */
    SqlToySqlIdChooserDialog(
            @NotNull Project project,
            @NotNull List<SqlIdOption> options,
            @NotNull String initialFilter
    ) {
        super(project, true);
        this.allOptions = List.copyOf(options);
        setTitle("选择 SqlToy sqlId");
        init();
        filterField.setText(initialFilter);
        applyFilter(initialFilter);
        if (!listModel.isEmpty()) {
            list.setSelectedIndex(0);
        }
        updateOkEnabled();
    }

    /**
     * 返回当前列表选中的 sqlId。
     *
     * @return 选中的 sqlId；未选中时返回 null
     */
    @Nullable String getSelectedSqlId() {
        SqlIdOption selected = list.getSelectedValue();
        return Objects.isNull(selected) ? null : selected.sqlId();
    }

    /**
     * 构建对话框主体面板，包含顶部关键字过滤框和候选 sqlId 列表。
     *
     * @return 对话框中心组件
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        root.setPreferredSize(new Dimension(JBUI.scale(480), JBUI.scale(360)));

        JPanel north = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        north.add(new JBLabel("输入关键字过滤，双击或确定后写入当前字符串："), BorderLayout.NORTH);
        filterField.getEmptyText().setText("过滤 sqlId…");
        filterField.getDocument().addDocumentListener(new DocumentAdapter() {
            /**
             * 输入关键字变更时实时刷新过滤结果并更新确定按钮状态。
             *
             * @param e 文档变更事件
             */
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                applyFilter(filterField.getText());
                updateOkEnabled();
            }
        });
        north.add(filterField, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            /**
             * 渲染候选列表项，展示 sqlId、所属 XML 文件名和图标。
             *
             * @param list         列表组件
             * @param value        当前项对象
             * @param index        项索引
             * @param isSelected   是否选中
             * @param cellHasFocus 是否有焦点
             * @return 渲染后的组件
             */
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus
            ) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof SqlIdOption option) {
                    setText(option.sqlId() + "  (" + option.fileName() + ")");
                    setIcon(SqlToyIcons.SQL_MARKER);
                }
                return this;
            }
        });
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateOkEnabled();
            }
        });
        list.addMouseListener(new MouseAdapter() {
            /**
             * 双击已选中的候选条目时直接触发确定操作。
             *
             * @param e 鼠标点击事件
             */
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() >= 2 && Objects.nonNull(list.getSelectedValue())) {
                    doOKAction();
                }
            }
        });
        root.add(new JBScrollPane(list), BorderLayout.CENTER);
        return root;
    }

    /**
     * 指定对话框打开时的默认焦点组件为关键字过滤输入框。
     *
     * @return 过滤输入框组件
     */
    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return filterField;
    }

    /**
     * 按输入关键字（大小写不敏感）过滤 sqlId 或所属文件名，并尽量保持原选中项。
     *
     * @param rawFilter 用户输入的原始过滤文本
     */
    private void applyFilter(@NotNull String rawFilter) {
        String filter = rawFilter.trim().toLowerCase(Locale.ROOT);
        List<SqlIdOption> matched = new ArrayList<>();
        for (SqlIdOption option : allOptions) {
            if (filter.isEmpty()
                    || option.sqlId().toLowerCase(Locale.ROOT).contains(filter)
                    || option.fileName().toLowerCase(Locale.ROOT).contains(filter)) {
                matched.add(option);
            }
        }

        SqlIdOption previous = list.getSelectedValue();
        listModel.clear();
        for (SqlIdOption option : matched) {
            listModel.addElement(option);
        }

        if (Objects.nonNull(previous) && matched.contains(previous)) {
            list.setSelectedValue(previous, true);
        } else if (!matched.isEmpty()) {
            list.setSelectedIndex(0);
        }
    }

    /**
     * 根据当前是否存在选中项更新确定按钮可用状态。
     */
    private void updateOkEnabled() {
        setOKActionEnabled(Objects.nonNull(list.getSelectedValue()));
    }

    /**
     * 对话框使用的纯文本 sqlId 候选项，不持有底层 PSI 引用。
     *
     * @param sqlId    sqlId 名称
     * @param fileName 来源 XML 文件名
     */
    record SqlIdOption(@NotNull String sqlId, @NotNull String fileName) {
    }
}
