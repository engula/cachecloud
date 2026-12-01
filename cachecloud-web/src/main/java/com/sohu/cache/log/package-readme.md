# `com.sohu.cache.log`

Module: `cachecloud-web` · Logback appender that mirrors task-flow logs into Redis.

## Purpose
Bridges Logback and the task-flow log view. Log events emitted during task execution with the `task_logger` marker and a `taskStepFlowId` in the MDC are formatted into one line and appended (`RPUSH`) to a Redis list, which the task-flow page reads back. Touch it to change what is captured or the line format.

## Key classes
| Class | Role |
|---|---|
| `TaskFlowRecordAppender` | `@Component` extending Logback `AppenderBase<ILoggingEvent>`. For events whose marker is `BaseTask.MARKER_NAME` and whose MDC has `TaskConstants.TASK_STEP_FLOW_ID`, formats a line and calls `AssistRedisService.rpush` on `cc:taskflow:{taskFlowId}`. |
| `CustLogAppenderInit` | `@Component` `ApplicationRunner` that, after startup, attaches `TaskFlowRecordAppender` to the Logback root logger (only if the SLF4J backend is a `LoggerContext`). |

## How it's wired
Both are component-scanned beans. The appender is not declared in `logback-spring.xml`; `CustLogAppenderInit` attaches it programmatically, so it applies in addition to whatever appenders the XML configures for the active profile. `append` runs synchronously on the logging thread.

## Dependencies
- Uses: `com.sohu.cache.redis.AssistRedisService` (Redis configured by `cachecloud.redis.main.host/port/password`), `com.sohu.cache.task.BaseTask` (`MARKER_NAME`), `com.sohu.cache.task.constant.TaskConstants`, `com.sohu.cache.util.ConstUtils.getTaskFlowRedisKey`.
- Used by: log output of `com.sohu.cache.task` — `TaskServiceImpl` puts `taskStepFlowId` in the MDC and logs with `BaseTask.marker`; tasks log with the same marker. `com.sohu.cache.web.controller.TaskController` reads the lists back with `lrange(key, 0, -1)`.

## Notes
- Line format: `yyyy-MM-dd HH:mm:ss.SSS {thread} LEVEL SimpleClassName - message`.
- Events carrying the marker but without `taskStepFlowId` in the MDC are dropped.
- Redis errors are caught inside `AssistRedisServiceImpl.rpush` and logged at WARN; they do not reach the caller. No TTL is set on the `cc:taskflow:*` keys by this package or by `TaskController`.
