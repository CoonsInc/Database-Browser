package org.databasebrowser.app;

import java.util.Map;
import javafx.application.Application;
import javafx.stage.Stage;
import org.databasebrowser.core.application.services.ConnectionService;
import org.databasebrowser.core.application.services.CsvService;
import org.databasebrowser.core.port.AdapterFactory;
import org.databasebrowser.io.cache.TemporaryResultStorage;
import org.databasebrowser.io.csv.CsvFiles;
import org.databasebrowser.io.file.LocalTextFiles;
import org.databasebrowser.sqlite.SqliteAdapterFactory;
import org.databasebrowser.ui.MainWindow;

public final class BrowserApplication extends Application {
    private static final Map<String, AdapterFactory> ADAPTERS =
        Map.of(SqliteAdapterFactory.ID, new SqliteAdapterFactory());

    private ConnectionService connections;
    private MainWindow window;

    @Override
    public void start(Stage stage) {
        connections = new ConnectionService(ADAPTERS, new LocalTextFiles(), TemporaryResultStorage::new);
        window = new MainWindow(stage, connections, new CsvService(new CsvFiles()));
        window.show();
    }

    @Override
    public void stop() {
        try {
            if (window != null) {
                window.close();
            }
        } finally {
            if (connections != null) {
                new Thread(connections::close, "connection-shutdown").start();
            }
        }
    }
}
