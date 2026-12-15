package org.databasebrowser.ui.query;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.DataFormat;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.text.Text;
import org.databasebrowser.core.domain.plan.GroupNode;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.plan.ScanNode;
import org.databasebrowser.core.domain.plan.SearchNode;
import org.databasebrowser.core.domain.plan.SortNode;
import org.databasebrowser.core.domain.plan.detail.AccessPath;
import org.databasebrowser.core.domain.plan.detail.DirectAccess;
import org.databasebrowser.core.domain.plan.detail.IndexAccess;
import org.databasebrowser.core.domain.plan.detail.PlanMethod;
import org.databasebrowser.core.domain.plan.detail.PrimaryKeyAccess;

/**
 * Вкладка «План»: дерево запроса — карточки узлов с отводами, как на графе плана.
 * Узлы приходят из ядра как есть — здесь только подпись, раскраска и сравнение.
 */
final class PlanPane extends BorderPane {
    private static final double CARD_WIDTH = 260;
    private static final double INDENT = 28;
    private static final double RAIL = 18;
    private static final double LINE_INSET = 14;
    private static final double GAP_Y = 12;

    /** Подписанный узел: текст карточки плюс раскраска и флаг отличия от запомненного плана. */
    private record Row(PlanNode plan, String operation, String detail,
                       String condition, String note, String marker, boolean changed) {}

    /** Карточка узла в дереве: позиция нужна для рисования отводов. */
    private static final class View {
        final Row row;
        final VBox card;
        final List<View> children = new ArrayList<>();
        double x;
        double y;

        View(Row row, VBox card) {
            this.row = row;
            this.card = card;
        }
    }

    private final PlanGraph graph = new PlanGraph();
    private final ScrollPane scroll = new ScrollPane(graph);
    private final Label placeholder = new Label("План пуст — нажмите «План»");
    private final TextArea raw = new TextArea();
    private final Button copy = new Button("Копировать весь план");

    private List<PlanNode> nodes = List.of();
    private View selected;

    PlanPane(Consumer<String> status) {
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("plan-scroll");
        placeholder.setPadding(new Insets(12));

        raw.setEditable(false);
        raw.setWrapText(true);
        raw.getStyleClass().add("sql-text");
        raw.getStyleClass().add("plan-raw");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        copy.setOnAction(event -> {
            StringBuilder builder = new StringBuilder();
            appendRaw(nodes, 0, builder);
            Clipboard.getSystemClipboard().setContent(Map.of(DataFormat.PLAIN_TEXT, builder.toString()));
            status.accept("План скопирован");
        });
        HBox bottom = new HBox(8, new Label("Исходный вывод узла"), spacer, copy);
        bottom.setPadding(new Insets(4, 0, 0, 0));
        VBox bottomBox = new VBox(4, bottom, raw);

        setCenter(placeholder);
        setBottom(bottomBox);
    }

    void show(List<PlanNode> plan) {
        show(plan, null);
    }

    /**
     * @param plan      узлы из {@code SqlService.explain}
     * @param compareTo запомненный план для подсветки отличий по типу доступа или {@code null}
     */
    void show(List<PlanNode> plan, List<PlanNode> compareTo) {
        nodes = plan;
        selected = null;
        raw.clear();

        List<PlanNode> flat = new ArrayList<>();
        flatten(plan, flat);
        List<PlanNode> flatOther = new ArrayList<>();
        flatten(compareTo == null ? List.of() : compareTo, flatOther);

        AtomicInteger cursor = new AtomicInteger();
        List<View> views = new ArrayList<>();
        for (PlanNode node : plan) {
            views.add(buildView(node, flat, flatOther, cursor));
        }
        graph.setViews(views);
        setCenter(plan.isEmpty() ? placeholder : scroll);
    }

    /** Сводка «Полных переборов: … » для подписи над деревом. */
    static String summarize(List<PlanNode> plan) {
        List<PlanNode> flat = new ArrayList<>();
        flatten(plan, flat);
        if (flat.isEmpty()) {
            return "";
        }
        long scans = flat.stream().filter(ScanNode.class::isInstance).count();
        long searches = flat.stream().filter(SearchNode.class::isInstance).count();
        long services = flat.stream()
            .filter(node -> node instanceof SortNode || node instanceof GroupNode)
            .count();
        String text = "Полных переборов: " + scans
            + " · Поисков по индексу: " + searches
            + " · Сортировок/группировок: " + services;
        return scans > 0 ? text + " · возможно, не хватает индекса" : text;
    }

    private View buildView(PlanNode node, List<PlanNode> flat, List<PlanNode> other, AtomicInteger cursor) {
        Row row = rowFor(node, differsAt(flat, other, cursor.getAndIncrement()));
        View view = new View(row, cardFor(row));
        view.card.setOnMousePressed(event -> select(view));
        node.children().forEach(child -> view.children.add(buildView(child, flat, other, cursor)));
        return view;
    }

    private void select(View view) {
        if (selected != null) {
            selected.card.getStyleClass().remove("plan-card-selected");
        }
        selected = view;
        view.card.getStyleClass().add("plan-card-selected");
        raw.setText(view.row.plan().raw());
    }

    /** Отличается ли тип доступа узла от узла запомненного плана на той же позиции обхода. */
    private static boolean differsAt(List<PlanNode> flat, List<PlanNode> other, int position) {
        if (other.isEmpty()) {
            return false;
        }
        if (position >= other.size()) {
            return true;
        }
        return !accessOf(flat.get(position)).equals(accessOf(other.get(position)));
    }

    private static Row rowFor(PlanNode node, boolean changed) {
        if (node instanceof ScanNode scan) {
            return new Row(node, "сканирование", scan.source() + " · " + accessText(scan.accessPath(), true),
                    "", "", "plan-dot-scan", changed);
        }
        if (node instanceof SearchNode search) {
            return new Row(node, "поиск", search.source() + " · " + accessText(search.accessPath(), false),
                    search.condition(), "", "plan-dot-search", changed);
        }
        if (node instanceof SortNode sort) {
            return new Row(node, "сортировка", "", "",
                    serviceNote("упорядочивание результатов", sort.method()), "plan-dot-service", changed);
        }
        if (node instanceof GroupNode group) {
            return new Row(node, "группировка", "", "",
                    serviceNote("подготовка группировки", group.method()), "plan-dot-service", changed);
        }
        // UnknownNode: исходную строку показываем прямо в карточке.
        return new Row(node, "неизвестный узел", "", "", node.raw(), "plan-dot-unknown", changed);
    }

    private static String accessText(AccessPath path, boolean scan) {
        if (path instanceof DirectAccess) {
            return scan ? "полный перебор таблицы" : "прямой доступ";
        }
        if (path instanceof PrimaryKeyAccess) {
            return "первичный ключ";
        }
        if (path instanceof IndexAccess index) {
            return (index.covering() ? "покрывающий индекс " : "индекс ") + index.name();
        }
        // Пути адаптера (например, автоматический индекс SQLite) подписывает сам адаптер.
        return path.displayName();
    }

    /** Тот же текст доступа, что и в карточке, — для сравнения планов. */
    private static String accessOf(PlanNode node) {
        if (node instanceof ScanNode scan) {
            return accessText(scan.accessPath(), true);
        }
        if (node instanceof SearchNode search) {
            return accessText(search.accessPath(), false);
        }
        return "";
    }

    private static String serviceNote(String purpose, Optional<PlanMethod> method) {
        return "служебный узел: " + purpose + " · "
            + method.map(value -> "временная структура: " + value.displayName())
                    .orElse("без временной структуры");
    }

    private static VBox cardFor(Row row) {
        Text dot = new Text("●");
        dot.getStyleClass().add(row.marker());
        Label operation = new Label(row.operation());
        operation.getStyleClass().add("plan-op");
        HBox head = new HBox(6, dot, operation);
        head.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(2, head);
        card.getStyleClass().add("plan-card");
        if (row.changed()) {
            card.getStyleClass().add("plan-card-changed");
        }
        addLine(card, row.detail());
        addLine(card, row.condition());
        addLine(card, row.note());
        card.setPrefWidth(CARD_WIDTH);
        card.setMaxWidth(CARD_WIDTH);
        return card;
    }

    private static void addLine(VBox card, String text) {
        if (text.isEmpty()) {
            return;
        }
        Label line = new Label(text);
        line.getStyleClass().add("plan-dim");
        line.setWrapText(true);
        card.getChildren().add(line);
    }

    private static void flatten(List<PlanNode> nodes, List<PlanNode> into) {
        for (PlanNode node : nodes) {
            into.add(node);
            flatten(node.children(), into);
        }
    }

    private static void appendRaw(List<PlanNode> nodes, int depth, StringBuilder into) {
        for (PlanNode node : nodes) {
            into.append("  ".repeat(depth)).append(node.raw()).append('\n');
            appendRaw(node.children(), depth + 1, into);
        }
    }

    /** Вертикальное дерево карточек: узел, ниже — дети с отступом, соединены отводами. */
    private static final class PlanGraph extends Region {
        private static final Color LINK_COLOR = Color.web("#b7c3ce");

        private final List<View> views = new ArrayList<>();
        private final List<Line> segments = new ArrayList<>();
        private int segmentCursor;

        PlanGraph() {
            getStyleClass().add("plan-graph");
        }

        void setViews(List<View> newViews) {
            views.clear();
            views.addAll(newViews);
            List<Node> children = new ArrayList<>();
            int needed = 0;
            for (View view : views) {
                needed += countSegments(view);
            }
            while (segments.size() < needed) {
                Line line = new Line();
                line.setStroke(LINK_COLOR);
                line.setStrokeWidth(1.2);
                segments.add(line);
            }
            children.addAll(segments);
            collectCards(views, children);
            getChildren().setAll(children);
            requestLayout();
        }

        private static int countSegments(View view) {
            int count = view.children.isEmpty() ? 0 : 1 + view.children.size();
            for (View child : view.children) {
                count += countSegments(child);
            }
            return count;
        }

        private static void collectCards(List<View> views, List<Node> into) {
            for (View view : views) {
                into.add(view.card);
                collectCards(view.children, into);
            }
        }

        @Override
        protected double computePrefWidth(double height) {
            return measurement()[0];
        }

        @Override
        protected double computePrefHeight(double width) {
            return measurement()[1];
        }

        private double[] measurement() {
            double[] y = {0};
            double[] right = {0};
            for (View view : views) {
                measure(view, 0, y, right);
            }
            return new double[] {right[0] + 16, y[0] + 8};
        }

        private void measure(View view, int depth, double[] y, double[] right) {
            right[0] = Math.max(right[0], depth * INDENT + RAIL + CARD_WIDTH);
            y[0] += view.card.prefHeight(CARD_WIDTH) + GAP_Y;
            for (View child : view.children) {
                measure(child, depth + 1, y, right);
            }
        }

        @Override
        protected void layoutChildren() {
            double[] y = {8};
            for (View view : views) {
                place(view, 0, y);
            }
            segmentCursor = 0;
            for (View view : views) {
                links(view);
            }
            while (segmentCursor < segments.size()) {
                reset(segments.get(segmentCursor++), 0, 0, 0, 0);
            }
        }

        private void place(View view, int depth, double[] y) {
            double height = view.card.prefHeight(CARD_WIDTH);
            view.x = depth * INDENT + RAIL;
            view.y = y[0];
            view.card.resizeRelocate(view.x, view.y, CARD_WIDTH, height);
            y[0] += height + GAP_Y;
            for (View child : view.children) {
                place(child, depth + 1, y);
            }
        }

        private void links(View view) {
            if (view.children.isEmpty()) {
                return;
            }
            double rail = view.x + LINE_INSET;
            View last = view.children.get(view.children.size() - 1);
            segment(rail, view.y + view.card.getHeight() + 4, rail, last.y + last.card.getHeight() / 2);
            for (View child : view.children) {
                double center = child.y + child.card.getHeight() / 2;
                segment(rail, center, child.x - 1, center);
                links(child);
            }
        }

        private void segment(double x1, double y1, double x2, double y2) {
            if (segmentCursor < segments.size()) {
                reset(segments.get(segmentCursor), x1, y1, x2, y2);
            }
            segmentCursor++;
        }

        private static void reset(Line line, double x1, double y1, double x2, double y2) {
            line.setStartX(x1);
            line.setStartY(y1);
            line.setEndX(x2);
            line.setEndY(y2);
        }
    }
}
