package com.runisys.orbit.spacevisibility.application.space;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.VisibilityTaskResultEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.mapper.VisibilityTaskResultMapper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 持久化异步可见性规划任务的提交记录与终态结果，并提供任务结果记录的查询维护能力。 任务提交时写入请求原文与待处理状态，任务进入终态时回填状态、进度、错误信息、
 * 规划结果（仅成功）与完成时刻；运行中的进度仍以内存任务表为准，不落库。 初始提交必须与完整快照同事务可靠保存；失败即拒绝调度。终态保存失败保留日志与既有降级。
 * 终态回填分两步：先独立更新状态等小字段（数据库可用时及时收敛），成功任务再单独写入结果 JSON； 结果 JSON 过大超出数据库写入限制（如 MySQL
 * max_allowed_packet）或序列化失败时， 降级为在 ERROR_MESSAGE_ 中记录说明文字，任务状态保持 SUCCEEDED。
 */
@Service
@org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
public class VisibilityTaskResultService implements PlanningTaskService.PlanningTaskListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(VisibilityTaskResultService.class);

    private static final long MAX_PAGE_SIZE = 200L;
    private static final int MAX_ERROR_MESSAGE_LENGTH = 1024;
    private static final int MAX_REMARK_LENGTH = 512;
    private static final String TASK_TYPE_VISIBILITY = "VISIBILITY";

    private final VisibilityTaskResultMapper taskResultMapper;
    private final ObjectMapper objectMapper;

    public VisibilityTaskResultService(VisibilityTaskResultMapper taskResultMapper, ObjectMapper objectMapper) {
        this.taskResultMapper = taskResultMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 保留旧内部记录方法签名，仅记录不投递。生产异步门面始终使用三参数重载， 在目录捕获事务内同时保存完整快照；本重载也不再吞掉序列化或插入失败。
     *
     * @param taskId 异步任务标识
     * @param request 提交时的可见性规划请求
     */
    public void recordSubmitted(String taskId, SpacePlanningModels.VisibilityPlanRequest request) {
        recordSubmitted(taskId, request, null);
    }

    /** 与捕获目录的事务共用连接，序列化/插入失败整体回滚，严禁提交后伪造PENDING。 */
    public void recordSubmitted(
            String taskId,
            SpacePlanningModels.VisibilityPlanRequest request,
            PlanningInputSnapshot snapshot) {
        try {
            VisibilityTaskResultEntity entity = new VisibilityTaskResultEntity();
            entity.setTaskId(taskId);
            entity.setTaskType(TASK_TYPE_VISIBILITY);
            entity.setStatus(PlanningTask.Status.PENDING.name());
            entity.setRequestJson(objectMapper.writeValueAsString(request));
            if (snapshot != null) {
                entity.setSnapshotSchemaVersion(PlanningInputSnapshot.SCHEMA_VERSION);
                entity.setCatalogSnapshotJson(snapshot.json());
                entity.setCatalogVersionsJson(snapshot.versionsJson());
            }
            entity.setCreateTime(LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC));
            if (taskResultMapper.insert(entity) != 1) throw new IllegalStateException("任务插入未成功");
        } catch (Exception exception) {
            throw new com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels
                    .CatalogException("TASK_SNAPSHOT_FAILED", "任务输入快照保存失败", 500);
        }
    }

    /**
     * 任务进入终态时分两步回填：先更新状态、进度、错误信息与完成时刻等小字段， 成功任务再单独写入规划结果 JSON，避免大结果写入失败时状态信息一并丢失。
     *
     * @param task 已进入终态的任务对象
     */
    @Override
    // afterCommit回调仍绑定原连接；挂起该连接，维持原先小状态先自动提交、大结果独立降级的边界。
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void onTerminal(PlanningTask task) {
        updateTerminalState(task);
        if (task.getStatus() == PlanningTask.Status.SUCCEEDED) {
            persistResultJson(task);
            persistSkippedPairs(task);
        }
    }

    /** 第一步：只更新状态、进度、错误与完成时刻等小字段，数据库可用时及时收敛 PENDING。 */
    private void updateTerminalState(PlanningTask task) {
        try {
            VisibilityTaskResultEntity entity = new VisibilityTaskResultEntity();
            entity.setStatus(task.getStatus().name());
            entity.setTotalPairs(task.getTotalPairs());
            entity.setCompletedPairs(task.getCompletedPairs());
            entity.setErrorMessage(truncate(task.getErrorMessage(), MAX_ERROR_MESSAGE_LENGTH));
            entity.setCompleteTime(task.getCompletedAt() == null ? null
                    : LocalDateTime.ofInstant(task.getCompletedAt(), ZoneOffset.UTC));
            int updated = taskResultMapper.update(entity, new LambdaUpdateWrapper<VisibilityTaskResultEntity>()
                    .eq(VisibilityTaskResultEntity::getTaskId, task.getTaskId()));
            if (updated == 0) {
                LOGGER.warn("持久化可见性规划任务终态时未找到提交记录：taskId={}", task.getTaskId());
            }
        } catch (Exception exception) {
            LOGGER.warn("持久化可见性规划任务终态失败：taskId={}，原因={}", task.getTaskId(), exception.getMessage());
        }
    }

    /**
     * 第二步：成功任务单独写入规划结果 JSON 原文。
     * 结果过大超出数据库写入限制或序列化失败时，降级为在错误信息列写入说明文字。
     */
    private void persistResultJson(PlanningTask task) {
        String resultJson;
        try {
            resultJson = objectMapper.writeValueAsString(task.getResult());
        } catch (Exception exception) {
            LOGGER.warn("序列化可见性规划任务结果失败：taskId={}，原因={}", task.getTaskId(), exception.getMessage());
            markResultNotPersisted(task.getTaskId(), "任务计算成功，但结果 JSON 序列化失败，未持久化；请重新提交规划获取结果");
            return;
        }
        try {
            VisibilityTaskResultEntity entity = new VisibilityTaskResultEntity();
            entity.setResultJson(resultJson);
            int updated = taskResultMapper.update(entity, new LambdaUpdateWrapper<VisibilityTaskResultEntity>()
                    .eq(VisibilityTaskResultEntity::getTaskId, task.getTaskId()));
            if (updated == 0) {
                LOGGER.warn("持久化可见性规划任务结果时未找到提交记录：taskId={}", task.getTaskId());
            }
        } catch (Exception exception) {
            LOGGER.warn("持久化可见性规划任务结果 JSON 失败：taskId={}，结果字符数={}，原因={}",
                    task.getTaskId(), resultJson.length(), exception.getMessage());
            markResultNotPersisted(task.getTaskId(), "任务计算成功，但结果 JSON（" + resultJson.length()
                    + " 字符）超出数据库写入限制，未持久化；请重新提交规划获取结果");
        }
    }

    /**
     * 将接口展示上限之外的跳过组合一并持久化。该字段独立写入，确保结果 JSON 因数据库包大小
     * 无法落库时，仍可在任务明细中追溯完整的坏数据组合。
     */
    private void persistSkippedPairs(PlanningTask task) {
        if (task.getResult() == null || task.getResult().getAllSkippedPairs() == null
                || task.getResult().getAllSkippedPairs().isEmpty()) {
            return;
        }
        String skippedPairsJson;
        try {
            skippedPairsJson = objectMapper.writeValueAsString(task.getResult().getAllSkippedPairs());
        } catch (Exception exception) {
            LOGGER.warn("序列化可见性规划任务跳过组合失败：taskId={}，原因={}",
                    task.getTaskId(), exception.getMessage());
            return;
        }
        try {
            VisibilityTaskResultEntity entity = new VisibilityTaskResultEntity();
            entity.setSkippedPairsJson(skippedPairsJson);
            int updated = taskResultMapper.update(entity, new LambdaUpdateWrapper<VisibilityTaskResultEntity>()
                    .eq(VisibilityTaskResultEntity::getTaskId, task.getTaskId()));
            if (updated == 0) {
                LOGGER.warn("持久化可见性规划任务跳过组合时未找到提交记录：taskId={}", task.getTaskId());
            }
        } catch (Exception exception) {
            LOGGER.warn("持久化可见性规划任务跳过组合失败：taskId={}，跳过组合数={}，原因={}",
                    task.getTaskId(), task.getResult().getAllSkippedPairs().size(), exception.getMessage());
        }
    }

    /** 结果 JSON 无法持久化时，用小字段更新把降级说明写入错误信息列；该兜底写入失败只记日志。 */
    private void markResultNotPersisted(String taskId, String message) {
        try {
            VisibilityTaskResultEntity entity = new VisibilityTaskResultEntity();
            entity.setErrorMessage(truncate(message, MAX_ERROR_MESSAGE_LENGTH));
            taskResultMapper.update(entity, new LambdaUpdateWrapper<VisibilityTaskResultEntity>()
                    .eq(VisibilityTaskResultEntity::getTaskId, taskId));
        } catch (Exception exception) {
            LOGGER.warn("写入可见性规划任务结果降级说明失败：taskId={}，原因={}", taskId, exception.getMessage());
        }
    }

    /**
     * 分页查询任务结果记录，不包含请求与结果 JSON 大字段，按提交时刻倒序。
     *
     * @param pageNumber 页码，从 1 开始
     * @param pageSize 每页记录数，最大为 200
     * @param status 任务状态筛选（PENDING/RUNNING/SUCCEEDED/FAILED/CANCELLED），可为空
     * @param keyword 匹配任务标识或备注的关键字，可为空
     * @return 任务结果记录分页结果
     */
    public SpacePlanningModels.PageResponse<SpacePlanningModels.VisibilityTaskResultSummaryResponse> page(long pageNumber,
                                                                                                long pageSize,
                                                                                                String status,
                                                                                                String keyword) {
        Page<VisibilityTaskResultEntity> page = new Page<VisibilityTaskResultEntity>(
                validatePageNumber(pageNumber), validatePageSize(pageSize));
        LambdaQueryWrapper<VisibilityTaskResultEntity> query = new LambdaQueryWrapper<VisibilityTaskResultEntity>()
                .select(VisibilityTaskResultEntity::getId, VisibilityTaskResultEntity::getTaskId,
                        VisibilityTaskResultEntity::getTaskType, VisibilityTaskResultEntity::getStatus,
                        VisibilityTaskResultEntity::getTotalPairs, VisibilityTaskResultEntity::getCompletedPairs,
                        VisibilityTaskResultEntity::getErrorMessage, VisibilityTaskResultEntity::getRemark,
                        VisibilityTaskResultEntity::getCreateTime, VisibilityTaskResultEntity::getCompleteTime)
                .orderByDesc(VisibilityTaskResultEntity::getCreateTime)
                .orderByDesc(VisibilityTaskResultEntity::getId);
        if (status != null && !status.trim().isEmpty()) {
            query.eq(VisibilityTaskResultEntity::getStatus, parseStatus(status));
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            String normalizedKeyword = keyword.trim();
            query.and(condition -> condition.like(VisibilityTaskResultEntity::getTaskId, normalizedKeyword)
                    .or().like(VisibilityTaskResultEntity::getRemark, normalizedKeyword));
        }
        taskResultMapper.selectPage(page, query);
        List<SpacePlanningModels.VisibilityTaskResultSummaryResponse> records = page.getRecords().stream()
                .map(SpacePlanningModels.VisibilityTaskResultSummaryResponse::new)
                .collect(Collectors.toList());
        return new SpacePlanningModels.PageResponse<SpacePlanningModels.VisibilityTaskResultSummaryResponse>(
                page.getTotal(), page.getCurrent(), page.getSize(), records);
    }

    /**
     * 按主键读取任务结果记录全字段，包含请求与结果 JSON 原文。
     *
     * @param id 记录主键
     * @return 记录明细；记录不存在时返回 null
     */
    public SpacePlanningModels.VisibilityTaskResultDetailResponse findDetail(Long id) {
        VisibilityTaskResultEntity entity = taskResultMapper.selectById(id);
        return entity == null ? null : new SpacePlanningModels.VisibilityTaskResultDetailResponse(entity);
    }

    /**
     * 更新任务结果记录的用户备注；传入空值表示清除备注。
     *
     * @param id 记录主键
     * @param remark 备注内容，最长 512 字符，可为空
     * @return 更新后的记录明细；记录不存在时返回 null
     */
    public SpacePlanningModels.VisibilityTaskResultDetailResponse updateRemark(Long id, String remark) {
        if (remark != null && remark.length() > MAX_REMARK_LENGTH) {
            throw new IllegalArgumentException("备注长度不能超过 512 字符");
        }
        // 备注允许显式清空；实体部分更新默认忽略 null，会生成缺少 SET 的 SQL。
        // 按主键仅设置备注列，令 null 真实写入数据库，同时保留任务状态、进度、时间及 JSON 等其他字段。
        if (taskResultMapper.update(null, new LambdaUpdateWrapper<VisibilityTaskResultEntity>()
                .eq(VisibilityTaskResultEntity::getId, id)
                .set(VisibilityTaskResultEntity::getRemark, remark)) == 0) {
            return null;
        }
        return findDetail(id);
    }

    /**
     * 保存“确认选择”明细:请求体原序列化入 SELECTION_JSON_,以最后一次提交为准。
     *
     * @param id 任务结果记录主键
     * @param request 确认选择请求(勾选目标明细 + 合并完整时段)
     * @return 回执(记录标识、目标数、合并段数)与更新后明细;记录不存在时返回 null
     */
    public SpacePlanningModels.VisibilityTaskResultSelectionResponse updateSelection(
            Long id, SpacePlanningModels.VisibilityTaskResultSelectionRequest request) {
        if (request == null || request.getSelections() == null || !request.getSelections().isArray()
                || request.getSelections().size() == 0) {
            throw new IllegalArgumentException("确认选择内容无效:selections 不能为空");
        }
        VisibilityTaskResultEntity entity = taskResultMapper.selectById(id);
        if (entity == null) {
            return null;
        }
        String selectionJson;
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            selectionJson = mapper.writeValueAsString(request);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalArgumentException("确认选择内容序列化失败");
        }
        VisibilityTaskResultEntity update = new VisibilityTaskResultEntity();
        update.setId(id);
        update.setSelectionJson(selectionJson);
        if (taskResultMapper.updateById(update) == 0) {
            return null;
        }
        if (request.getRemark() != null) {
            entity.setRemark(request.getRemark());
        }
        int selectionCount = request.getSelections().size();
        int mergedSegments = 0;
        com.fasterxml.jackson.databind.JsonNode range = request.getMergedTimeRange();
        if (range != null && range.has("segments") && range.get("segments").isArray()) {
            mergedSegments = range.get("segments").size();
        }
        SpacePlanningModels.VisibilityTaskResultDetailResponse detail = findDetail(id);
        return new SpacePlanningModels.VisibilityTaskResultSelectionResponse(String.valueOf(id), true,
                selectionCount, mergedSegments, "确认选择已保存", detail);
    }

    /**
     * 删除任务结果记录。
     *
     * @param id 记录主键
     * @return 是否删除了记录；记录不存在时返回 false
     */
    public boolean delete(Long id) {
        VisibilityTaskResultEntity current = taskResultMapper.selectById(id);
        if (current == null) return false;
        if ("PENDING".equals(current.getStatus()) || "RUNNING".equals(current.getStatus()))
            throw new com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels
                    .CatalogException("TASK_ACTIVE", "运行中的任务记录不能删除", 409);
        return taskResultMapper.delete(
                        new LambdaQueryWrapper<VisibilityTaskResultEntity>()
                                .eq(VisibilityTaskResultEntity::getId, id)
                                .notIn(VisibilityTaskResultEntity::getStatus, "PENDING", "RUNNING"))
                > 0;
    }

    /** 单实例启动后只收敛未保存终态的旧记录；保留请求/快照/结果/选择，不领取、不续算。 */
    @javax.annotation.PostConstruct
    public void recoverInterruptedTasks() {
        taskResultMapper.update(
                null,
                new LambdaUpdateWrapper<VisibilityTaskResultEntity>()
                        .in(VisibilityTaskResultEntity::getStatus, "PENDING", "RUNNING")
                        .set(VisibilityTaskResultEntity::getStatus, "FAILED")
                        .set(VisibilityTaskResultEntity::getErrorMessage, "上次进程未保存终态，未自动续算")
                        .set(
                                VisibilityTaskResultEntity::getCompleteTime,
                                LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC)));
    }

    /** 内存丢失或TTL到期仅从持久化记录只读回显，不访问当前目录。 */
    public VisibilityTaskResultEntity findByTaskId(String id) {
        return taskResultMapper.selectOne(
                new LambdaQueryWrapper<VisibilityTaskResultEntity>()
                        .eq(VisibilityTaskResultEntity::getTaskId, id));
    }
    /** 只读已保存的成功结果；缺失/损坏JSON明确不可回显，不重新计算。 */
    public com.fasterxml.jackson.databind.JsonNode persistedResult(
            VisibilityTaskResultEntity entity) {
        if (!"SUCCEEDED".equals(entity.getStatus()) || entity.getResultJson() == null) return null;
        try {
            return objectMapper.readTree(entity.getResultJson());
        } catch (Exception e) {
            return null;
        }
    }
    /** 历史进度仅使用已保存计数及快照已知目标数，缺信息时采用原DTO允许的0。 */
    public SpacePlanningModels.PlanningTaskStatusResponse persistedStatus(
            VisibilityTaskResultEntity e) {
        long totalTargets = 0, completedTargets = 0;
        try {
            if (e.getCatalogSnapshotJson() != null) {
                com.fasterxml.jackson.databind.JsonNode n =
                        objectMapper.readTree(e.getCatalogSnapshotJson());
                totalTargets = n.path("targets").size();
                int observers = n.path("satellites").size();
                if (observers > 0 && e.getCompletedPairs() != null)
                    completedTargets = e.getCompletedPairs() / observers;
            }
        } catch (Exception ignored) {
            /* 历史损坏快照不补当前目录，不伪造进度。 */
        }
        return new SpacePlanningModels.PlanningTaskStatusResponse(
                e.getTaskId(),
                e.getStatus(),
                e.getTotalPairs() == null ? 0 : e.getTotalPairs(),
                e.getCompletedPairs() == null ? 0 : e.getCompletedPairs(),
                totalTargets,
                completedTargets,
                e.getErrorMessage(),
                e.getCreateTime() == null ? null : e.getCreateTime().toInstant(ZoneOffset.UTC),
                e.getCompleteTime() == null ? null : e.getCompleteTime().toInstant(ZoneOffset.UTC));
    }

    /** 校验状态筛选值，非法状态直接提示调用方。 */
    private String parseStatus(String status) {
        try {
            return PlanningTask.Status.valueOf(status.trim()).name();
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("任务状态筛选无效");
        }
    }

    /** 校验页码，避免无效页码导致数据库产生不可预期的偏移量。 */
    private long validatePageNumber(long pageNumber) {
        if (pageNumber < 1L) {
            throw new IllegalArgumentException("页码必须大于 0");
        }
        return pageNumber;
    }

    /** 校验并限制单页记录数，避免单次请求读取过多记录。 */
    private long validatePageSize(long pageSize) {
        if (pageSize < 1L || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("每页记录数必须在 1 到 200 之间");
        }
        return pageSize;
    }

    /** 按列长度截断可空文本，避免超长内容写入失败。 */
    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
