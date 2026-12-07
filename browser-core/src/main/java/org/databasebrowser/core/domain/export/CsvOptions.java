package org.databasebrowser.core.domain.export;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public record CsvOptions(boolean header, char delimiter, Charset charset,
    String nullText, boolean quoteAll, int batchSize) {
    public static CsvOptions defaults() {
        return new CsvOptions(true, ',', StandardCharsets.UTF_8, "NULL", false, 1000);
    }
}
