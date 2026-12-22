package org.databasebrowser.ui.schema;

import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.stage.Window;
import org.databasebrowser.core.application.services.SchemaService;
import org.databasebrowser.core.domain.Database;
import org.databasebrowser.core.domain.SchemaChangeDraft;
import org.databasebrowser.ui.common.BackgroundTasks;
import org.databasebrowser.ui.common.Dialogs;
import org.databasebrowser.ui.common.ErrorText;

/** Единый путь изменения схемы: prepare в фоне, предпросмотр, apply в фоне, обновлённый снимок. */
public final class SchemaChangeFlow {
    private SchemaChangeFlow() {}

    public static void run(Window owner, BackgroundTasks tasks, SchemaService service, String title,
        Supplier<SchemaChangeDraft> prepare, Consumer<Database> applied) {
        run(owner, tasks, service, title, () -> "", prepare, applied);
    }

    /** notes выполняется в фоне вместе с prepare (например, сбор зависимостей для удаления). */
    public static void run(Window owner, BackgroundTasks tasks, SchemaService service, String title,
        Supplier<String> notes, Supplier<SchemaChangeDraft> prepare, Consumer<Database> applied) {
        tasks.submit(() -> new Prepared(notes.get(), prepare.get()), prepared -> {
            String messages = Stream.concat(
                    prepared.notes().isBlank() ? Stream.<String>empty() : Stream.of(prepared.notes()),
                    Stream.concat(prepared.draft().warnings().stream(), prepared.draft().errors().stream()))
                .collect(Collectors.joining("\n"));
            if (prepared.draft().blocked()) {
                var failure = prepared.draft().failure();
                Dialogs.preview(owner, title, failure == null ? messages : ErrorText.text(failure),
                    prepared.draft().ddl(), ButtonType.OK);
                return;
            }
            var apply = new ButtonType("Применить", ButtonBar.ButtonData.OK_DONE);
            if (!Dialogs.preview(owner, title, messages, prepared.draft().ddl(), apply)) {
                return;
            }
            tasks.submit(() -> {
                service.applyChange(prepared.draft());
                return service.readSchema();
            }, applied);
        });
    }

    private record Prepared(String notes, SchemaChangeDraft draft) {}
}
