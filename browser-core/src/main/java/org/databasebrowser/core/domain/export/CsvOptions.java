package org.databasebrowser.core.domain.export;

import java.nio.charset.Charset;

public record CsvOptions(boolean headers, char delimiter, Charset charset, String nullText,
    Escaping escaping, int batchSize) {}
