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

/**
 * 可搜索的 SqlToy sqlId 单选对话框。
 *
 * @author ax
 * @date 2026-12-05
 */
final class SqlToySqlIdChooserDialog extends DialogWrapper {

    private final List<SqlToySqlIdXmlResolver.SqlIdTarget> allTargets;
    private final DefaultListModel<SqlToySqlIdXmlResolver.SqlIdTarget> listModel = new DefaultListModel<>();
    private final JBList<SqlToySqlIdXmlResolver.SqlIdTarget> list = new JBList<>(listModel);
    private final JBTextField filterField = new JBTextField();

    /**
     * @param project        当前项目
     * @param targets        全部 sqlId 目标
     * @param initialFilter  初始过滤前缀（可为当前字面量内容）
     */
    SqlToySqlIdChooserDialog(
            @NotNull Project project,
            @NotNull List<SqlToySqlIdXmlResolver.SqlIdTarget> targets,
            @NotNull String initialFilter
    ) {
        super(project, true);
        this.allTargets = List.copyOf(targets);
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
     * @return 选中的 sqlId；未选中时 null
     */
    @Nullable String getSelectedSqlId() {
        SqlToySqlIdXmlResolver.SqlIdTarget selected = list.getSelectedValue();
        return selected == null ? null : selected.sqlId();
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        root.setPreferredSize(new Dimension(JBUI.scale(480), JBUI.scale(360)));

        JPanel north = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        north.add(new JBLabel("输入关键字过滤，双击或确定后写入当前字符串："), BorderLayout.NORTH);
        filterField.getEmptyText().setText("过滤 sqlId…");
        filterField.getDocument().addDocumentListener(new DocumentAdapter() {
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
            @Override
            public Component getListCellRendererComponent(
                    javax.swing.JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus
            ) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof SqlToySqlIdXmlResolver.SqlIdTarget target) {
                    setText(target.sqlId() + "  (" + target.fileName() + ")");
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
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() >= 2 && list.getSelectedValue() != null) {
                    doOKAction();
                }
            }
        });
        root.add(new JBScrollPane(list), BorderLayout.CENTER);
        return root;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return filterField;
    }

    private void applyFilter(@NotNull String rawFilter) {
        String filter = rawFilter.trim().toLowerCase(Locale.ROOT);
        List<SqlToySqlIdXmlResolver.SqlIdTarget> matched = new ArrayList<>();
        for (SqlToySqlIdXmlResolver.SqlIdTarget target : allTargets) {
            if (filter.isEmpty()
                    || target.sqlId().toLowerCase(Locale.ROOT).contains(filter)
                    || target.fileName().toLowerCase(Locale.ROOT).contains(filter)) {
                matched.add(target);
            }
        }

        SqlToySqlIdXmlResolver.SqlIdTarget previous = list.getSelectedValue();
        listModel.clear();
        for (SqlToySqlIdXmlResolver.SqlIdTarget target : matched) {
            listModel.addElement(target);
        }

        if (previous != null && matched.contains(previous)) {
            list.setSelectedValue(previous, true);
        } else if (!matched.isEmpty()) {
            list.setSelectedIndex(0);
        }
    }

    private void updateOkEnabled() {
        setOKActionEnabled(list.getSelectedValue() != null);
    }
}
