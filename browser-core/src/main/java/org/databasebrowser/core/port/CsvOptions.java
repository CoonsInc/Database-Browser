package org.databasebrowser.core.port;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public record CsvOptions(RowScope scope, boolean header, char delimiter, Charset charset,
    String nullText, boolean quoteAll, int batchSize) {
    public static CsvOptions selectedBatch() {
        return new CsvOptions(RowScope.SELECTED_BATCH, true, ',', StandardCharsets.UTF_8, "NULL", false, 1000);
    }
}
