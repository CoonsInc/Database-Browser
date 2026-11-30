package org.databasebrowser.core.domain.export;

import java.nio.charset.Charset;

public record TextOptions(Charset charset, boolean overwrite) {}
