package org.databasebrowser.core.port;

import java.util.Objects;
import org.databasebrowser.core.domain.connection.ConnectionOptions;
import org.databasebrowser.core.domain.connection.IdentifierRules;
import org.databasebrowser.core.domain.id.AdapterId;

/**
 * Состояние портов изолировано по сессиям. Для каждой сессии возможен свой набор портов.
 * Неизменяемые правила сравнения имён доступны до подключения.
 */
public interface AdapterProvider<T extends ConnectionOptions> {
    AdapterId id();

    /** Возвращает тип настроек для проверки перед открытием подключения. */
    Class<T> optionsType();

    IdentifierRules identifierRules();

    AdapterPorts<T> ports();

    record AdapterPorts<T extends ConnectionOptions>(ConnectionPort<T> connection,
        DatabaseInfoPort info, SchemaReaderPort schema, SchemaChangePort changes, SqlExecutionPort sql,
        QueryPlanPort plans, DdlExportPort ddl) {
        public AdapterPorts {
            Objects.requireNonNull(connection);
            Objects.requireNonNull(info);
            Objects.requireNonNull(schema);
            Objects.requireNonNull(changes);
            Objects.requireNonNull(sql);
            Objects.requireNonNull(plans);
            Objects.requireNonNull(ddl);
        }
    }
}
