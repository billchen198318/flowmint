package org.qifu.fm.domain.dataaction;

import java.io.IOException;
import java.io.OutputStream;
import java.sql.BatchUpdateException;
import java.sql.Statement;
import java.util.ArrayList;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.datasource.FmDataSourcePoolRegistry;
import org.qifu.fm.dto.view.FmDataActionExecutionView;
import org.qifu.fm.entity.FmDataAction;
import org.qifu.fm.entity.FmDataActionStep;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

@Component
public class FmDataActionExecutor {

	private final FmDataSourcePoolRegistry poolRegistry;
	private final FmDataActionParameterResolver parameterResolver;
	private final FmDataActionSqlValidator sqlValidator;
	private final FmDataActionExecutionAuditRecorder auditRecorder;
	private final FmDataActionRateLimiter rateLimiter;
	private final FmDataActionContinueConditionEvaluator conditionEvaluator;
	private final ObjectMapper objectMapper;

	public FmDataActionExecutor(FmDataSourcePoolRegistry poolRegistry,
			FmDataActionParameterResolver parameterResolver,
			FmDataActionSqlValidator sqlValidator,
			FmDataActionExecutionAuditRecorder auditRecorder,
			FmDataActionRateLimiter rateLimiter,
			FmDataActionContinueConditionEvaluator conditionEvaluator,
			ObjectMapper objectMapper) {
		this.poolRegistry = poolRegistry;
		this.parameterResolver = parameterResolver;
		this.sqlValidator = sqlValidator;
		this.auditRecorder = auditRecorder;
		this.rateLimiter = rateLimiter;
		this.conditionEvaluator = conditionEvaluator;
		this.objectMapper = objectMapper;
	}

	public void stream(FmDataAction action, Integer versionNo,
			List<FmDataActionStep> steps, Map<String, Object> request,
			String loginAccount, OutputStream outputStream) throws ServiceException {
		String executionId = UUID.randomUUID().toString();
		Instant startedAt = Instant.now();
		Throwable failure = null;
		Map<String, Object> parameters = Map.of();
		try {
			parameters = parameterResolver.resolve(
					action.getRequestSchema(), request, action.getTenantId(), loginAccount);
			validateSteps(action, steps, parameters.keySet());
			FmDataActionStep step = requireStreamingStep(action, steps);
			rateLimiter.check(action, loginAccount);
			DataSource dataSource = poolRegistry.get(
					action.getTenantId(), action.getPoolId());
			NamedParameterJdbcTemplate jdbcTemplate =
					new NamedParameterJdbcTemplate(dataSource);
			jdbcTemplate.getJdbcTemplate().setQueryTimeout(
					step.getQueryTimeoutSeconds() == null
							? 30 : step.getQueryTimeoutSeconds());
			int maxRows = step.getMaxRows() == null ? 1000 : step.getMaxRows();
			jdbcTemplate.getJdbcTemplate().setMaxRows(maxRows + 1);
			int[] rowCount = {0};
			jdbcTemplate.query(step.getSqlContent(), parameters, resultSet -> {
				rowCount[0]++;
				if (rowCount[0] > maxRows) {
					throw new DataActionStreamRuntimeException(
							new ServiceException("Streaming result exceeds Step maxRows"));
				}
				Map<String, Object> row = new LinkedHashMap<>();
				var metadata = resultSet.getMetaData();
				for (int index = 1; index <= metadata.getColumnCount(); index++) {
					String columnName = toLowerCamel(metadata.getColumnLabel(index));
					if (row.containsKey(columnName)) {
						throw new DataActionStreamRuntimeException(
								new ServiceException("Duplicate streaming column: " + columnName));
					}
					row.put(columnName, resultSet.getObject(index));
				}
				try {
					outputStream.write(objectMapper.writeValueAsBytes(row));
					outputStream.write('\n');
					outputStream.flush();
				} catch (IOException exception) {
					throw new DataActionStreamRuntimeException(exception);
				}
			});
		} catch (DataActionStreamRuntimeException exception) {
			failure = exception.getCause();
			if (exception.getCause() instanceof ServiceException serviceException) {
				throw serviceException;
			}
			throw new ServiceException("Data Action streaming output failed");
		} catch (ServiceException exception) {
			failure = exception;
			throw exception;
		} catch (RuntimeException exception) {
			failure = exception;
			throw exception;
		} finally {
			auditRecorder.record(executionId, action, versionNo, loginAccount,
					false, steps == null ? 0 : steps.size(), parameters.size(),
					startedAt, failure);
		}
	}

	static FmDataActionStep requireStreamingStep(FmDataAction action,
			List<FmDataActionStep> steps) throws ServiceException {
		List<FmDataActionStep> activeSteps = steps.stream()
				.filter(step -> "ACTIVE".equals(step.getStatus())).toList();
		if (!"QUERY".equals(action.getActionType()) || activeSteps.size() != 1) {
			throw new ServiceException(
					"Streaming requires a QUERY Action with exactly one active Step");
		}
		FmDataActionStep step = activeSteps.get(0);
		if (!"SELECT_LIST".equals(step.getStatementType())
				|| !"ONCE".equals(step.getExecutionMode())
				|| (step.getRetryCount() != null && step.getRetryCount() > 0)) {
			throw new ServiceException(
					"Streaming requires an ONCE SELECT_LIST Step without retry");
		}
		return step;
	}

	public FmDataActionExecutionView execute(FmDataAction action,
			Integer versionNo, List<FmDataActionStep> steps,
			Map<String, Object> request, String loginAccount,
			boolean rollback) throws ServiceException {
		String executionId = UUID.randomUUID().toString();
		Instant startedAt = Instant.now();
		Throwable failure = null;
		Map<String, Object> parameters = Map.of();
		try {
			parameters = parameterResolver.resolve(
					action.getRequestSchema(), request, action.getTenantId(), loginAccount);
			validateSteps(action, steps, parameters.keySet());
			DataSource dataSource = poolRegistry.get(
					action.getTenantId(), action.getPoolId());
			NamedParameterJdbcTemplate jdbcTemplate =
					new NamedParameterJdbcTemplate(dataSource);
			rateLimiter.check(action, loginAccount);
			Map<String, Object> data;
			if ("TRANSACTION".equals(action.getActionType()) || rollback) {
				data = executeInTransaction(dataSource, jdbcTemplate,
						steps, parameters, request, action.getRequestSchema(), rollback);
			} else {
				data = executeSteps(jdbcTemplate, steps, parameters,
						request, action.getRequestSchema());
			}
			return new FmDataActionExecutionView(executionId,
					action.getActionCode(), versionNo, rollback, data);
		} catch (ServiceException exception) {
			failure = exception;
			throw exception;
		} catch (RuntimeException exception) {
			failure = exception;
			throw exception;
		} finally {
			auditRecorder.record(executionId, action, versionNo, loginAccount,
					rollback, steps == null ? 0 : steps.size(), parameters.size(),
					startedAt, failure);
		}
	}

	private Map<String, Object> executeInTransaction(DataSource dataSource,
			NamedParameterJdbcTemplate jdbcTemplate,
			List<FmDataActionStep> steps, Map<String, Object> parameters,
			Map<String, Object> request, String requestSchema,
			boolean rollback) throws ServiceException {
		PlatformTransactionManager transactionManager =
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(
						dataSource);
		TransactionTemplate transactionTemplate =
				new TransactionTemplate(transactionManager);
		transactionTemplate.setPropagationBehavior(
				TransactionDefinition.PROPAGATION_REQUIRED);
		try {
			return transactionTemplate.execute(status -> {
				try {
					Map<String, Object> result = executeSteps(
							jdbcTemplate, steps, parameters, request, requestSchema);
					if (rollback) {
						status.setRollbackOnly();
					}
					return result;
				} catch (ServiceException exception) {
					throw new DataActionRuntimeException(exception);
				}
			});
		} catch (DataActionRuntimeException exception) {
			throw exception.getServiceException();
		}
	}

	private Map<String, Object> executeSteps(
			NamedParameterJdbcTemplate jdbcTemplate,
			List<FmDataActionStep> steps, Map<String, Object> parameters,
			Map<String, Object> request, String requestSchema)
			throws ServiceException {
		Map<String, Object> data = new LinkedHashMap<>();
		for (FmDataActionStep step : steps) {
			if (!"ACTIVE".equals(step.getStatus())) {
				continue;
			}
			try {
				if (!conditionEvaluator.evaluate(step.getContinueCondition(), request, data)) {
					continue;
				}
				jdbcTemplate.getJdbcTemplate().setQueryTimeout(
						step.getQueryTimeoutSeconds() == null
								? 30 : step.getQueryTimeoutSeconds());
				Object result;
				if ("FOR_EACH".equals(step.getExecutionMode())) {
					result = executeForEach(jdbcTemplate, step, parameters,
							request, requestSchema, data);
				} else {
					Map<String, Object> stepParameters = parameterResolver.resolveForStep(
							requestSchema, parameters, request, data, null);
					result = executeStepWithRetry(jdbcTemplate, step, stepParameters);
				}
				if (!"NONE".equals(step.getResultMode())) {
					data.put(step.getResultKey(), result);
				}
			} catch (ServiceException exception) {
				throw exception;
			} catch (Exception exception) {
				throw new ServiceException("Data Action Step 執行失敗："
						+ step.getStepCode());
			}
		}
		return data;
	}

	private Object executeStepWithRetry(
			NamedParameterJdbcTemplate jdbcTemplate,
			FmDataActionStep step,
			Map<String, Object> parameters) throws ServiceException {
		int retryCount = step.getRetryCount() == null ? 0 : step.getRetryCount();
		int attempt = 0;
		while (true) {
			try {
				return executeStep(jdbcTemplate, step, parameters);
			} catch (TransientDataAccessException | RecoverableDataAccessException exception) {
				if (attempt >= retryCount) {
					throw exception;
				}
				attempt++;
				pauseBeforeRetry(step);
			}
		}
	}

	private void pauseBeforeRetry(FmDataActionStep step) throws ServiceException {
		int delay = step.getRetryDelayMillis() == null ? 0 : step.getRetryDelayMillis();
		if (delay <= 0) {
			return;
		}
		try {
			Thread.sleep(delay);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new ServiceException("Data Action Step 重試等待被中斷");
		}
	}

	private Object executeForEach(NamedParameterJdbcTemplate jdbcTemplate,
			FmDataActionStep step, Map<String, Object> baseParameters,
			Map<String, Object> request, String requestSchema,
			Map<String, Object> stepResults) throws ServiceException {
		Object source = parameterResolver.readRequestPath(request, step.getArrayPath());
		if (!(source instanceof List<?> items)) {
			throw new ServiceException("FOR_EACH Array Path 不是陣列："
					+ step.getStepCode());
		}
		int maxItems = step.getMaxRows() == null ? 1000 : step.getMaxRows();
		if (items.size() > maxItems) {
			throw new ServiceException("FOR_EACH 筆數超過上限：" + step.getStepCode());
		}
		List<Map<String, Object>> batchParameters = new ArrayList<>();
		for (Object item : items) {
			batchParameters.add(parameterResolver.resolveForStep(requestSchema,
					baseParameters, request, stepResults, item));
		}
		if ("GENERATED_KEY".equals(step.getResultMode())) {
			List<Object> keys = new ArrayList<>();
			int affectedRows = 0;
			for (int index = 0; index < batchParameters.size(); index++) {
				Map<String, Object> result;
				try {
					result = executeMutation(jdbcTemplate, step, batchParameters.get(index), true);
				} catch (ServiceException exception) {
					throw new ServiceException(exception.getMessage() + "，索引 " + index);
				} catch (org.springframework.dao.DataAccessException exception) {
					throw batchFailure(step, index);
				}
				affectedRows += (Integer) result.get("affectedRows");
				keys.add(result.get("generatedKey"));
			}
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("affectedRows", affectedRows);
			result.put("generatedKeys", keys);
			return result;
		}
		SqlParameterSource[] batch = batchParameters.stream()
				.map(MapSqlParameterSource::new)
				.toArray(SqlParameterSource[]::new);
		int[] counts;
		try {
			counts = jdbcTemplate.batchUpdate(step.getSqlContent(), batch);
		} catch (org.springframework.dao.DataAccessException exception) {
			for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
				if (cause instanceof BatchUpdateException failure) {
					throw batchFailure(step, failedIndex(failure.getUpdateCounts(), batch.length));
				}
			}
			throw exception;
		}
		int affectedRows = 0;
		for (int index = 0; index < counts.length; index++) {
			int count = counts[index];
			if (count == Statement.EXECUTE_FAILED) {
				throw batchFailure(step, index);
			}
			if (step.getExpectAffectedRows() != null
					&& step.getExpectAffectedRows() != count) {
				throw new ServiceException("Affected Rows 不符合預期："
						+ step.getStepCode() + "，索引 " + index);
			}
			affectedRows += Math.max(count, 0);
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("affectedRows", affectedRows);
		result.put("batchSize", items.size());
		return result;
	}

	// JDBC drivers can continue with EXECUTE_FAILED or stop after the successful prefix.
	static int failedIndex(int[] counts, int size) {
		if (counts == null || counts.length > size) {
			return -1;
		}
		for (int index = 0; index < counts.length; index++) {
			if (counts[index] == Statement.EXECUTE_FAILED) {
				return index;
			}
		}
		return counts.length < size ? counts.length : -1;
	}

	private ServiceException batchFailure(FmDataActionStep step, int index) {
		return new ServiceException("Data Action Step 執行失敗：" + step.getStepCode()
				+ (index < 0 ? "" : "，索引 " + index));
	}

	private Object executeStep(NamedParameterJdbcTemplate jdbcTemplate,
			FmDataActionStep step, Map<String, Object> parameters)
			throws ServiceException {
		jdbcTemplate.getJdbcTemplate().setMaxRows(
				step.getMaxRows() == null ? 1000 : step.getMaxRows() + 1);
		String statementType = step.getStatementType();
		if ("SELECT_ONE".equals(statementType)) {
			List<Map<String, Object>> rows = normalizeRows(jdbcTemplate.queryForList(
					step.getSqlContent(), parameters), step.getMaxRows());
			if (rows.size() > 1) {
				throw new ServiceException("SELECT_ONE 回傳超過一筆資料");
			}
			return rows.isEmpty() ? null : rows.get(0);
		}
		if ("SELECT_LIST".equals(statementType)) {
			if (parameters.containsKey("page") || parameters.containsKey("pageSize")) {
				return executePagedList(jdbcTemplate, step, parameters);
			}
			return normalizeRows(jdbcTemplate.queryForList(
					step.getSqlContent(), parameters), step.getMaxRows());
		}
		return executeMutation(jdbcTemplate, step, parameters,
				"GENERATED_KEY".equals(step.getResultMode()));
	}

	private Map<String, Object> executePagedList(
			NamedParameterJdbcTemplate jdbcTemplate, FmDataActionStep step,
			Map<String, Object> parameters) throws ServiceException {
		if (!(parameters.get("page") instanceof Integer page)
				|| !(parameters.get("pageSize") instanceof Integer pageSize)) {
			throw new ServiceException("分頁查詢必須同時提供 page 與 pageSize");
		}
		int maxPageSize = Math.min(10000,
				step.getMaxRows() == null ? 1000 : step.getMaxRows());
		if (page < 1 || pageSize < 1 || pageSize > maxPageSize) {
			throw new ServiceException("pageSize 超過 Step 最大回傳筆數");
		}
		long offsetValue = (long) (page - 1) * pageSize;
		if (parameters.containsKey("__fmPageSize") || parameters.containsKey("__fmOffset")) {
			throw new ServiceException("分頁參數名稱衝突");
		}
		String countSql = "SELECT COUNT(*) FROM ("
				+ stripTopLevelOrderBy(step.getSqlContent())
				+ ") FM_DATA_ACTION_COUNT";
		Long total = jdbcTemplate.queryForObject(countSql, parameters, Long.class);
		String databaseProduct = jdbcTemplate.getJdbcTemplate().execute(
				(ConnectionCallback<String>) connection ->
						connection.getMetaData().getDatabaseProductName());
		Map<String, Object> pageParameters = new LinkedHashMap<>(parameters);
		pageParameters.put("__fmPageSize", pageSize);
		pageParameters.put("__fmOffset", offsetValue);
		jdbcTemplate.getJdbcTemplate().setMaxRows(pageSize + 1);
		List<Map<String, Object>> items = normalizeRows(jdbcTemplate.queryForList(
				pageSql(step.getSqlContent(), databaseProduct), pageParameters), pageSize);
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("items", items);
		result.put("page", page);
		result.put("pageSize", pageSize);
		result.put("total", total == null ? 0L : total);
		result.put("totalPages", total == null ? 0L
				: (total + pageSize - 1) / pageSize);
		return result;
	}

	static String pageSql(String sql, String databaseProduct) throws ServiceException {
		String product = databaseProduct == null ? "" : databaseProduct.toUpperCase(Locale.ROOT);
		if (product.contains("MARIADB") || product.contains("MYSQL")) {
			return sql + " LIMIT :__fmPageSize OFFSET :__fmOffset";
		}
		if (product.contains("ORACLE")) {
			return sql + " OFFSET :__fmOffset ROWS FETCH NEXT :__fmPageSize ROWS ONLY";
		}
		if (product.contains("SQL SERVER")) {
			if (stripTopLevelOrderBy(sql).equals(sql)) {
				throw new ServiceException("SQL Server 分頁查詢需要最外層 ORDER BY");
			}
			return sql + " OFFSET :__fmOffset ROWS FETCH NEXT :__fmPageSize ROWS ONLY";
		}
		throw new ServiceException("不支援的分頁資料庫類型");
	}

	static String stripTopLevelOrderBy(String sql) {
		int depth = 0;
		char quote = 0;
		for (int index = 0; index < sql.length(); index++) {
			char current = sql.charAt(index);
			if (quote != 0) {
				char closing = quote == '[' ? ']' : quote;
				if (current == '\\' && quote != '[' && index + 1 < sql.length()) {
					index++;
				} else if (current == closing) {
					if (index + 1 < sql.length() && sql.charAt(index + 1) == closing) {
						index++;
					} else {
						quote = 0;
					}
				}
				continue;
			}
			if (current == '\'' || current == '"' || current == '[') {
				quote = current;
			} else if (current == '(') {
				depth++;
			} else if (current == ')') {
				depth--;
			} else if (depth == 0 && sql.regionMatches(true, index, "ORDER", 0, 5)
					&& (index == 0 || !Character.isLetterOrDigit(sql.charAt(index - 1)))) {
				int by = index + 5;
				if (by >= sql.length() || !Character.isWhitespace(sql.charAt(by))) continue;
				while (by < sql.length() && Character.isWhitespace(sql.charAt(by))) by++;
				if (by + 2 <= sql.length()
						&& sql.regionMatches(true, by, "BY", 0, 2)
						&& (by + 2 == sql.length()
								|| !Character.isLetterOrDigit(sql.charAt(by + 2)))) {
					return sql.substring(0, index).trim();
				}
			}
		}
		return sql;
	}

	private Map<String, Object> executeMutation(
			NamedParameterJdbcTemplate jdbcTemplate, FmDataActionStep step,
			Map<String, Object> parameters, boolean returnGeneratedKey)
			throws ServiceException {
		int affectedRows;
		KeyHolder keyHolder = null;
		if (returnGeneratedKey) {
			keyHolder = new GeneratedKeyHolder();
			affectedRows = jdbcTemplate.update(step.getSqlContent(),
					new MapSqlParameterSource(parameters), keyHolder);
		} else {
			affectedRows = jdbcTemplate.update(step.getSqlContent(), parameters);
		}
		if (step.getExpectAffectedRows() != null
				&& step.getExpectAffectedRows() != affectedRows) {
			throw new ServiceException("Affected Rows 不符合預期："
					+ step.getStepCode());
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("affectedRows", affectedRows);
		if (returnGeneratedKey) {
			Number key = keyHolder.getKey();
			if (key == null) {
				throw new ServiceException("資料庫未回傳 Generated Key："
						+ step.getStepCode());
			}
			result.put("generatedKey", key);
		}
		return result;
	}


	static List<Map<String, Object>> normalizeRows(
			List<Map<String, Object>> source, Integer configuredMaxRows)
			throws ServiceException {
		int maxRows = configuredMaxRows == null ? 1000 : configuredMaxRows;
		if (source.size() > maxRows) {
			throw new ServiceException("查詢結果超過最大回傳筆數");
		}
		List<Map<String, Object>> rows = new ArrayList<>();
		for (Map<String, Object> sourceRow : source) {
			Map<String, Object> row = new LinkedHashMap<>();
			for (Map.Entry<String, Object> column : sourceRow.entrySet()) {
				String normalized = toLowerCamel(column.getKey());
				if (row.containsKey(normalized)) {
					throw new ServiceException(
							"Data Action 回傳欄位正規化後重複：" + normalized);
				}
				row.put(normalized, column.getValue());
			}
			rows.add(row);
		}
		return rows;
	}

	private void validateSteps(FmDataAction action,
			List<FmDataActionStep> steps, Set<String> availableParameters)
			throws ServiceException {
		if (steps.isEmpty()) {
			throw new ServiceException("Data Action 至少需要一個 SQL Step");
		}
		for (FmDataActionStep step : steps) {
			sqlValidator.validate(step, action.getActionType(), availableParameters);
		}
	}

	static String toLowerCamel(String value) {
		if (!value.contains("_")) {
			boolean mixedCase = value.chars().anyMatch(Character::isLowerCase)
					&& value.chars().anyMatch(Character::isUpperCase);
			return mixedCase
					? Character.toLowerCase(value.charAt(0)) + value.substring(1)
					: value.toLowerCase(Locale.ROOT);
		}
		String[] segments = value.toLowerCase(Locale.ROOT).split("_");
		StringBuilder result = new StringBuilder(segments[0]);
		for (int index = 1; index < segments.length; index++) {
			if (!segments[index].isEmpty()) {
				result.append(Character.toUpperCase(segments[index].charAt(0)))
						.append(segments[index].substring(1));
			}
		}
		return result.toString();
	}

	private static final class DataActionRuntimeException
			extends RuntimeException {

		private static final long serialVersionUID = 1L;
		private final ServiceException serviceException;

		private DataActionRuntimeException(ServiceException serviceException) {
			super(serviceException);
			this.serviceException = serviceException;
		}

		private ServiceException getServiceException() {
			return serviceException;
		}
	}

	private static final class DataActionStreamRuntimeException
			extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private DataActionStreamRuntimeException(Throwable cause) {
			super(cause);
		}
	}
}
