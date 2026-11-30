package org.databasebrowser.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.databasebrowser.core.application.ChangeValidator;
import org.databasebrowser.core.application.schema.SchemaService;
import org.databasebrowser.core.application.session.ConnectionService;
import org.databasebrowser.core.application.session.SessionRegistry;
import org.databasebrowser.core.application.sql.SqlService;
import org.databasebrowser.core.domain.change.ApplyResult;
import org.databasebrowser.core.domain.change.ApplyStatus;
import org.databasebrowser.core.domain.change.plan.ChangePlan;
import org.databasebrowser.core.domain.change.plan.ChangeStep;
import org.databasebrowser.core.domain.change.plan.CheckKind;
import org.databasebrowser.core.domain.change.plan.DataCheck;
import org.databasebrowser.core.domain.change.plan.ExecutionRecipe;
import org.databasebrowser.core.domain.change.plan.Preparation;
import org.databasebrowser.core.domain.change.plan.PreparedChange;
import org.databasebrowser.core.domain.change.plan.Rollback;
import org.databasebrowser.core.domain.change.plan.StepKind;
import org.databasebrowser.core.domain.change.request.AddConstraint;
import org.databasebrowser.core.domain.change.request.ChangeKind;
import org.databasebrowser.core.domain.change.request.ChangeRequest;
import org.databasebrowser.core.domain.change.request.CreateTable;
import org.databasebrowser.core.domain.connection.Capabilities;
import org.databasebrowser.core.domain.connection.ConnectionOptions;
import org.databasebrowser.core.domain.connection.DatabaseInfo;
import org.databasebrowser.core.domain.connection.IdentifierRules;
import org.databasebrowser.core.domain.connection.Opened;
import org.databasebrowser.core.domain.connection.Settings;
import org.databasebrowser.core.domain.connection.Support;
import org.databasebrowser.core.domain.connection.SupportedType;
import org.databasebrowser.core.domain.error.CoreException;
import org.databasebrowser.core.domain.error.Diagnostic;
import org.databasebrowser.core.domain.error.ErrorCode;
import org.databasebrowser.core.domain.export.Ddl;
import org.databasebrowser.core.domain.export.DdlOptions;
import org.databasebrowser.core.domain.export.DependencyPolicy;
import org.databasebrowser.core.domain.export.RowScope;
import org.databasebrowser.core.domain.export.RowSource;
import org.databasebrowser.core.domain.export.Target;
import org.databasebrowser.core.domain.export.TextOptions;
import org.databasebrowser.core.domain.id.AdapterId;
import org.databasebrowser.core.domain.id.ChangePlanId;
import org.databasebrowser.core.domain.id.ObjectId;
import org.databasebrowser.core.domain.id.OperationId;
import org.databasebrowser.core.domain.id.ResultId;
import org.databasebrowser.core.domain.id.SessionId;
import org.databasebrowser.core.domain.plan.ExplainMode;
import org.databasebrowser.core.domain.plan.Metrics;
import org.databasebrowser.core.domain.plan.NodeType;
import org.databasebrowser.core.domain.plan.PlanNode;
import org.databasebrowser.core.domain.plan.QueryPlan;
import org.databasebrowser.core.domain.schema.Column;
import org.databasebrowser.core.domain.schema.DataType;
import org.databasebrowser.core.domain.schema.Definition;
import org.databasebrowser.core.domain.schema.Dependencies;
import org.databasebrowser.core.domain.schema.QualifiedName;
import org.databasebrowser.core.domain.schema.SchemaSnapshot;
import org.databasebrowser.core.domain.schema.Table;
import org.databasebrowser.core.domain.schema.constraint.PrimaryKey;
import org.databasebrowser.core.domain.schema.constraint.Unique;
import org.databasebrowser.core.domain.sql.CancelResult;
import org.databasebrowser.core.domain.sql.ExecutionMode;
import org.databasebrowser.core.domain.sql.SqlOptions;
import org.databasebrowser.core.domain.sql.SqlRequest;
import org.databasebrowser.core.domain.sql.TransactionPolicy;
import org.databasebrowser.core.domain.sql.result.ResultColumn;
import org.databasebrowser.core.domain.sql.result.Row;
import org.databasebrowser.core.domain.sql.result.RowBatch;
import org.databasebrowser.core.domain.sql.result.SqlExecution;
import org.databasebrowser.core.domain.sql.result.SqlStatus;
import org.databasebrowser.core.domain.sql.result.Statistics;
import org.databasebrowser.core.domain.sql.value.BinaryValue;
import org.databasebrowser.core.domain.sql.value.NumberValue;
import org.databasebrowser.core.port.AdapterProvider;
import org.databasebrowser.core.port.AdapterProvider.AdapterPorts;
import org.databasebrowser.core.port.ConnectionPort;
import org.databasebrowser.core.port.DatabaseInfoPort;
import org.databasebrowser.core.port.DdlExportPort;
import org.databasebrowser.core.port.QueryPlanPort;
import org.databasebrowser.core.port.SchemaChangePort;
import org.databasebrowser.core.port.SchemaReaderPort;
import org.databasebrowser.core.port.SqlExecutionPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CoreUseCasesTest {
    static final AdapterId ADAPTER = new AdapterId("test");
    static final Definition DEFINITION =
        new Definition(Optional.of("original SQL"), Map.of(), true);
    static final Dependencies DEPS =
        new Dependencies(List.of(), false, List.of("engine limitation"));
    static final Column COLUMN =
        new Column("id", new DataType("integer", List.of(), Optional.empty(), true), false,
            Optional.empty(), Map.of());

    record FakeOptions(String profile) implements ConnectionOptions {}

    static Settings<FakeOptions> settings(String name) {
        return new Settings<>(ADAPTER, name, new FakeOptions(name));
    }

    static class Fake implements AdapterProvider<FakeOptions>, ConnectionPort<FakeOptions>, DatabaseInfoPort,
                                 SchemaReaderPort, SchemaChangePort, SqlExecutionPort,
                                 QueryPlanPort, DdlExportPort {
        final Set<SessionId> live = ConcurrentHashMap.newKeySet();
        final Map<ResultId, SessionId> cursors = new ConcurrentHashMap<>();
        final Map<SessionId, String> tokens = new ConcurrentHashMap<>();
        int prepares, applies, fetches, disconnects;
        PreparedChange prepared, applied;
        CoreException connectError, executeError;
        boolean command, conflict, ambiguous;
        CountDownLatch started, release;
        volatile SessionId cancelled;
        QueryPlan queryPlan;

        public AdapterId id() {
            return ADAPTER;
        }

        public IdentifierRules identifierRules() {
            return String::equals;
        }

        @Override
        public Class<FakeOptions> optionsType() {
            return FakeOptions.class;
        }

        public AdapterPorts<FakeOptions> ports() {
            return new AdapterPorts<>(this, this, this, this, this, this, this);
        }

        public Opened connect(FakeOptions options) {
            if (connectError != null) {
                throw connectError;
            }
            SessionId id = new SessionId(UUID.randomUUID());
            live.add(id);
            tokens.put(id, "v1");
            return new Opened(id, getDatabaseInfo(id));
        }

        public boolean checkConnection(SessionId id) {
            return live.contains(id);
        }

        public void disconnect(SessionId id) {
            disconnects++;
            live.remove(id);
            cursors.entrySet().removeIf(e -> e.getValue().equals(id));
        }

        public DatabaseInfo getDatabaseInfo(SessionId id) {
            return new DatabaseInfo(ADAPTER, "TestDB", "1", Map.of());
        }

        public Capabilities getCapabilities(SessionId id) {
            Map<ChangeKind, Support> m = new EnumMap<>(ChangeKind.class);
            for (ChangeKind c : ChangeKind.values()) {
                m.put(c, Support.MIGRATION);
            }
            return new Capabilities(m, true, true, Set.of(ExecutionMode.SINGLE_STATEMENT),
                Set.of(TransactionPolicy.AUTOCOMMIT, TransactionPolicy.ATOMIC));
        }

        public List<SupportedType> getSupportedTypes(SessionId id) {
            return List.of(new SupportedType("integer", List.of(), Optional.empty()));
        }

        public SchemaSnapshot readSchema(SessionId id) {
            return new SchemaSnapshot(
                id, ADAPTER, tokens.get(id), List.of(), List.of(table(id, "existing")), DEPS);
        }

        public Definition readObjectDefinition(SessionId id, ObjectId o) {
            return DEFINITION;
        }

        public Dependencies findDependencies(SessionId id, ObjectId o) {
            return DEPS;
        }

        record Recipe(String token) implements ExecutionRecipe {}

        public PreparedChange prepareChange(SessionId id, ChangeRequest r) {
            prepares++;
            ChangePlan p = new ChangePlan(new ChangePlanId(UUID.randomUUID()), id, r, tokens.get(id),
                List.of(new ChangeStep(StepKind.COPY_DATA, "recreate", List.of("preview"))),
                List.of(new DataCheck(CheckKind.NOT_NULL, "check", Optional.empty())), Set.of(),
                DEPS, List.of(), List.of("possible loss"),
                new Rollback(true, true, "engine contract"), true);
            prepared = new PreparedChange(p, new Recipe(p.schemaToken()));
            return prepared;
        }

        public ApplyResult applyChange(SessionId id, PreparedChange p) {
            applies++;
            applied = p;
            if (ambiguous) {
                throw new CoreException(ErrorCode.OUTCOME_UNKNOWN, "transport lost");
            }
            return new ApplyResult(conflict || !tokens.get(id).equals(p.preview().schemaToken())
                    ? ApplyStatus.CONFLICT
                    : ApplyStatus.APPLIED,
                List.of(), Optional.empty());
        }

        public SqlExecution execute(SessionId id, SqlRequest r) {
            if (started != null) {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("cancel timeout");
                    }
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            if (executeError != null) {
                throw executeError;
            }
            Optional<ResultId> rid =
                command ? Optional.empty() : Optional.of(new ResultId(UUID.randomUUID()));
            rid.ifPresent(x -> cursors.put(x, id));
            return new SqlExecution(SqlStatus.SUCCEEDED, rid,
                List.of(new ResultColumn("id", Optional.of("integer"), Optional.empty())),
                new RowBatch(List.of(), command),
                new Statistics(Duration.ofMillis(1), 0,
                    command ? OptionalLong.of(3) : OptionalLong.empty(), OptionalLong.empty()),
                List.of());
        }

        public RowBatch fetchRows(SessionId id, ResultId rid, int size) {
            fetches++;
            return new RowBatch(
                List.of(new Row(List.of(new NumberValue(java.math.BigDecimal.ONE)))), true);
        }

        public CancelResult cancel(SessionId id, OperationId oid) {
            cancelled = id;
            if (release != null) {
                release.countDown();
            }
            return CancelResult.REQUESTED;
        }

        public void closeResult(SessionId id, ResultId rid) {
            cursors.remove(rid);
        }

        public QueryPlan explain(SessionId id, SqlRequest r, ExplainMode mode) {
            return queryPlan;
        }

        public Ddl generateDdl(SchemaSnapshot snapshot, DdlOptions options) {
            return new Ddl("-- original\nDDL;\n", List.of(), false);
        }
    }
    List<String> writes = new ArrayList<>();
    Fake fake;
    SessionRegistry sessions;
    ConnectionService connections;
    SqlService firstSql;
    SqlService secondSql;
    SchemaService firstSchema;
    SchemaService secondSchema;
    SessionId a, b;

    @BeforeEach
    void setup() {
        fake = new Fake();
        sessions = new SessionRegistry(List.of(fake));
        connections = sessions;
        var sql = new SqlService.Factory(sessions);
        var schema = new SchemaService.Factory(sessions, (target, text, opts) -> writes.add(text));
        a = connect();
        b = connect();
        firstSql = sql.forSession(a);
        secondSql = sql.forSession(b);
        firstSchema = schema.forSession(a);
        secondSchema = schema.forSession(b);
    }

    @AfterEach
    void shutdown() {
        sessions.close();
    }

    SessionId connect() {
        return connections.connect(settings("db"))
            .id();
    }

    static Table table(SessionId id, String name) {
        return new Table(new ObjectId(id, name),
            new QualifiedName(Optional.empty(), Optional.empty(), name), List.of(COLUMN), List.of(),
            DEFINITION);
    }

    static SqlRequest sqlRequest(SqlService sql) {
        return new SqlRequest(sql.newOperationId(), "select 1", List.of(),
            new SqlOptions(
                ExecutionMode.SINGLE_STATEMENT, TransactionPolicy.AUTOCOMMIT, 2, Duration.ZERO));
    }

    ChangePlan plan() {
        return firstSchema.prepareChange(new CreateTable(table(a, "new"))).plan().orElseThrow();
    }

    static void code(ErrorCode expected, org.junit.jupiter.api.function.Executable call) {
        assertEquals(expected, assertThrows(CoreException.class, call).code());
    }

    @Test
    void connectionsAndMetadata() {
        assertEquals(2, connections.list().size());
        assertTrue(connections.checkConnection(a));
        assertEquals("TestDB", connections.databaseInfo(a).product());
        assertEquals(1, firstSchema.supportedTypes().size());
        assertEquals(1, firstSchema.readSchema().objects().size());
        assertSame(DEFINITION, firstSchema.readObjectDefinition(new ObjectId(a, "existing")));
        assertFalse(firstSchema.findDependencies(new ObjectId(a, "existing")).complete());
        assertFalse(settings("SECRET")
                .toString()
                .contains("SECRET"));
    }

    @Test
    void unknownAndConnectionFailure() {
        code(ErrorCode.UNKNOWN_ADAPTER,
            () -> connections.connect(new Settings<>(new AdapterId("missing"), "db", new FakeOptions("db"))));
        fake.connectError = new CoreException(ErrorCode.CONNECTION, "safe");
        assertSame(fake.connectError, assertThrows(CoreException.class, this::connect));
        assertEquals(2, connections.list().size());
    }

    @Test
    void rejectsWrongOptionsTypeBeforeCreatingPorts() {
        Fake adapter = new Fake() {
            @Override
            public AdapterPorts<FakeOptions> ports() {
                throw new AssertionError("Порты создаются после проверки настроек");
            }
        };
        try (var registry = new SessionRegistry(List.of(adapter))) {
            var wrongOptions = new ConnectionOptions() {};
            var settings = new Settings<>(ADAPTER, "db", wrongOptions);
            code(ErrorCode.INVALID_INPUT, () -> registry.connect(settings));
            assertTrue(registry.list().isEmpty());
        }
    }

    @Test
    void validationAggregatesAndStopsAdapter() {
        Table t = new Table(new ObjectId(a, "bad"),
            new QualifiedName(Optional.empty(), Optional.empty(), ""), List.of(COLUMN, COLUMN),
            List.of(new PrimaryKey(Optional.empty(), List.of("missing")),
                new PrimaryKey(Optional.empty(), List.of("id"))),
            DEFINITION);
        Preparation out = firstSchema.prepareChange(new CreateTable(t));
        assertTrue(out.plan().isEmpty());
        assertTrue(out.problems().size() >= 4);
        assertEquals(0, fake.prepares);
        assertEquals(0, fake.applies);
    }

    @Test
    void exactPreparedPlanAndRepeat() {
        ChangePlan p = plan();
        assertEquals(0, fake.applies);
        assertEquals(ApplyStatus.APPLIED, firstSchema.applyChange(p.id()).status());
        assertSame(fake.prepared, fake.applied);
        code(ErrorCode.ALREADY_APPLIED, () -> firstSchema.applyChange(p.id()));
    }

    @Test
    void foreignUnknownAndStalePlans() {
        ChangePlan p = plan();
        code(ErrorCode.WRONG_SESSION, () -> secondSchema.applyChange(p.id()));
        code(ErrorCode.NOT_FOUND, () -> firstSchema.applyChange(new ChangePlanId(UUID.randomUUID())));
        fake.tokens.put(a, "v2");
        assertEquals(ApplyStatus.CONFLICT, firstSchema.applyChange(p.id()).status());
        assertEquals(1, fake.prepares);
        code(ErrorCode.ALREADY_APPLIED, () -> firstSchema.applyChange(p.id()));
    }

    @Test
    void ambiguousNeverRetried() {
        ChangePlan p = plan();
        fake.ambiguous = true;
        code(ErrorCode.OUTCOME_UNKNOWN, () -> firstSchema.applyChange(p.id()));
        code(ErrorCode.ALREADY_APPLIED, () -> firstSchema.applyChange(p.id()));
        assertEquals(1, fake.applies);
    }

    @Test
    void sqlRowsCommandAndOwnership() {
        SqlExecution out = firstSql.execute(sqlRequest(firstSql));
        ResultId rid = out.result().orElseThrow();
        assertTrue(out.statistics().totalRows().isEmpty());
        code(ErrorCode.WRONG_SESSION, () -> secondSql.fetchRows(rid, 2));
        assertTrue(firstSql.fetchRows(rid, 2).complete());
        assertTrue(firstSql.fetchRows(rid, 2).rows().isEmpty());
        assertEquals(1, fake.fetches);
        firstSql.closeResult(rid);
        firstSql.closeResult(rid);
        code(ErrorCode.NOT_FOUND, () -> firstSql.fetchRows(rid, 1));
        fake.command = true;
        SqlExecution command = secondSql.execute(sqlRequest(secondSql));
        assertTrue(command.result().isEmpty());
        assertEquals(3, command.statistics().affectedRows().orElseThrow());
    }

    @Test
    void objectIsolation() {
        code(ErrorCode.WRONG_SESSION, () -> secondSchema.readObjectDefinition(new ObjectId(a, "existing")));
        code(ErrorCode.WRONG_SESSION, () -> secondSchema.prepareChange(new CreateTable(table(a, "new"))));
    }

    @Test
    void closeIsolatedIdempotent() {
        firstSql.execute(sqlRequest(firstSql));
        secondSql.execute(sqlRequest(secondSql));
        connections.disconnect(a);
        connections.disconnect(a);
        assertEquals(1, fake.disconnects);
        assertEquals(Set.of(b), fake.live);
        assertEquals(Set.of(b), new HashSet<>(fake.cursors.values()));
        assertTrue(connections.checkConnection(b));
        code(ErrorCode.UNKNOWN_SESSION, () -> firstSql.execute(sqlRequest(firstSql)));
    }

    @Test
    void cancellationWhileRunning() throws Exception {
        fake.started = new CountDownLatch(1);
        fake.release = new CountDownLatch(1);
        SqlRequest request = sqlRequest(firstSql);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<SqlExecution> running = pool.submit(() -> firstSql.execute(request));
            assertTrue(fake.started.await(5, TimeUnit.SECONDS));
            code(ErrorCode.WRONG_SESSION, () -> secondSql.cancel(request.operationId()));
            assertEquals(CancelResult.REQUESTED, firstSql.cancel(request.operationId()));
            running.get(5, TimeUnit.SECONDS);
            assertEquals(a, fake.cancelled);
            assertEquals(CancelResult.NOT_ACTIVE, firstSql.cancel(request.operationId()));
        } finally {
            fake.release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void closeCancelsRunningWithoutBlockingOtherSession() throws Exception {
        fake.started = new CountDownLatch(1);
        fake.release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> running = pool.submit(() -> firstSql.execute(sqlRequest(firstSql)));
            assertTrue(fake.started.await(5, TimeUnit.SECONDS));
            assertTrue(connections.checkConnection(b));
            connections.disconnect(a);
            running.get(5, TimeUnit.SECONDS);
            assertEquals(a, fake.cancelled);
            assertTrue(fake.cursors.isEmpty());
        } finally {
            fake.release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void simultaneousApplyOnce() throws Exception {
        ChangePlan p = plan();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Object> attempt = () -> {
            start.await();
            try {
                return firstSchema.applyChange(p.id());
            } catch (CoreException e) {
                return e.code();
            }
        };
        try {
            Future<Object> one = pool.submit(attempt), two = pool.submit(attempt);
            start.countDown();
            List<Object> outcomes =
                List.of(one.get(5, TimeUnit.SECONDS), two.get(5, TimeUnit.SECONDS));
            assertEquals(1, outcomes.stream().filter(ApplyResult.class ::isInstance).count());
            assertTrue(outcomes.contains(ErrorCode.ALREADY_APPLIED));
            assertEquals(1, fake.applies);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void queryPlanPreservesUnknown() {
        Metrics metrics = new Metrics(
            Optional.empty(), Optional.empty(), OptionalLong.empty(), OptionalDouble.empty());
        PlanNode node =
            new PlanNode("x", NodeType.UNKNOWN, "VENDOR_OP", Optional.empty(), Optional.empty(),
                Optional.empty(), "raw node", metrics, Map.of("extra", "data"), List.of());
        fake.queryPlan =
            new QueryPlan(ExplainMode.ESTIMATED, List.of(node), "raw explain", "vendor-format", Map.of());
        QueryPlan out = firstSql.explain(sqlRequest(firstSql), ExplainMode.ESTIMATED);
        assertSame(fake.queryPlan, out);
        assertEquals("VENDOR_OP", out.roots().get(0).originalType());
        assertTrue(out.roots().get(0).metrics().cost().isEmpty());
        assertEquals("raw explain", out.rawOutput());
    }

    @Test
    void ddlUnchanged() {
        Ddl ddl = firstSchema.saveDdl(new DdlOptions(true, Set.of(), DependencyPolicy.INCLUDE),
            new Target("output"), new TextOptions(StandardCharsets.UTF_8, false));
        assertEquals(List.of(ddl.sql()), writes);
        assertEquals("-- original\nDDL;\n", writes.get(0));
        assertFalse(ddl.independentlyRestorable());
    }

    @Test
    void diagnosticsPreserved() {
        Diagnostic d = new Diagnostic(Optional.of("vendor"), Optional.of("state"), "safe detail");
        fake.executeError = new CoreException(ErrorCode.SQL, "syntax", List.of(), Optional.of(d));
        CoreException out = assertThrows(CoreException.class, () -> firstSql.execute(sqlRequest(firstSql)));
        assertSame(fake.executeError, out);
        assertEquals(d, out.diagnostic().orElseThrow());
    }

    @Test
    void immutableCollectionsAndBinary() {
        byte[] bytes = {1};
        BinaryValue value = new BinaryValue(bytes);
        bytes[0] = 2;
        value.value()[0] = 3;
        assertEquals(1, value.value()[0]);
        ChangePlan p = plan();
        assertThrows(UnsupportedOperationException.class, () -> p.steps().clear());
    }

    @Test
    void transferredCursorHasExclusiveOwnership() {
        ResultId rid = firstSql.execute(sqlRequest(firstSql)).result().orElseThrow();
        try (RowSource source = firstSql.remainingRows(rid)) {
            assertEquals(RowScope.REMAINING, source.scope());
            code(ErrorCode.CONFLICT, () -> firstSql.fetchRows(rid, 1));
            code(ErrorCode.CONFLICT, () -> firstSql.closeResult(rid));
            assertTrue(source.fetch(1).complete());
        }
        assertFalse(fake.cursors.containsKey(rid));
        code(ErrorCode.NOT_FOUND, () -> firstSql.fetchRows(rid, 1));
    }

    @Test
    void contextualConstraintValidation() {
        Preparation out = firstSchema.prepareChange(
            new AddConstraint(
                new ObjectId(a, "existing"), new Unique(Optional.empty(), List.of("missing"))));
        assertTrue(out.plan().isEmpty());
        assertTrue(out.problems().stream().anyMatch(p -> p.code().equals("unknown_column")));
        assertEquals(0, fake.prepares);
    }

    @Test
    void unsupportedCapabilitiesStopExecution() {
        Fake unsupported = new Fake() {
            @Override
            public Capabilities getCapabilities(SessionId id) {
                return new Capabilities(Map.of(), false, false, Set.of(), Set.of());
            }
        };
        try (var registry = new SessionRegistry(List.of(unsupported))) {
            SessionId id = registry.connect(settings("db")).id();
            var sql = new SqlService.Factory(registry).forSession(id);
            var schema = new SchemaService.Factory(registry, (target, text, opts) -> {}).forSession(id);

            code(ErrorCode.UNSUPPORTED, () -> schema.prepareChange(new CreateTable(table(id, "new"))));
            code(ErrorCode.UNSUPPORTED, () -> sql.execute(sqlRequest(sql)));
            code(ErrorCode.UNSUPPORTED, () -> sql.explain(sqlRequest(sql), ExplainMode.ESTIMATED));
            assertEquals(0, unsupported.prepares);
        }
    }

    @Test
    void operationCannotBeReused() {
        SqlRequest r = sqlRequest(firstSql);
        firstSql.execute(r);
        code(ErrorCode.CONFLICT, () -> firstSql.execute(r));
        code(ErrorCode.WRONG_SESSION, () -> secondSql.execute(r));
    }

    @Test
    void identifierRulesAreAdapterDefined() {
        ChangeValidator sensitive = new ChangeValidator(String::equals),
                        insensitive = new ChangeValidator(String::equalsIgnoreCase);
        Column upper = new Column("ID", COLUMN.type(), true, Optional.of("NULL"), Map.of());
        CreateTable request = new CreateTable(new Table(new ObjectId(a, "t"), table(a, "t").name(),
            List.of(COLUMN, upper), List.of(), DEFINITION));
        assertTrue(sensitive.validate(request).isEmpty());
        assertTrue(
            insensitive.validate(request).stream().anyMatch(p -> p.code().equals("duplicate")));
    }
}
