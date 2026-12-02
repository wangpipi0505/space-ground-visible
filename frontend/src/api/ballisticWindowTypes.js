export {}

/**
 * 原 DTO 根数草稿：米/度，无目录根数时留空；epochUtc 为字面 UTC，空值沿原服务缺省历元。
 * @typedef {Object} SatelliteOrbitDraft
 * @property {number | null} semiMajorAxisM
 * @property {number | null} eccentricity
 * @property {number | null} inclinationDeg
 * @property {number | null} raanDeg
 * @property {number | null} argumentOfPerigeeDeg
 * @property {number | null} meanAnomalyDeg
 * @property {string} epochUtc
 */

/**
 * T21 单一卫星草稿，直接供 T22 提交，不复制另一份载荷配置。
 * @typedef {Object} BallisticSatelliteDraft
 * 继承字段：SatelliteOrbitDraft。
 * @property {string} satelliteId
 * @property {string} name
 * @property {BallisticPayloadDefinition[]} payloads
 */

/**
 * csvPath 仅来自成功上传引用或受支持远程地址；目标身份在增删后不复用。
 * 选择目标类型后附带相对发射时刻的阶段秒数与最低海拔高度（米）。
 * @typedef {Object} BallisticTargetInput
 * @property {string} targetId
 * @property {string} targetName
 * @property {string} csvPath
 * @property {string} [baseLaunchUTC]
 * @property {'BALLISTIC' | 'HYPERSONIC'} [targetType]
 * @property {number} [boostDurationSec]
 * @property {number} [glideStartSec]
 * @property {number} [glideEndSec]
 * @property {number} [reentryStartSec]
 * @property {number} [minimumAltitudeM]
 */

/**
 * 原 VisibilityRequest 白名单；秒、long 安全整数、原模型，无浏览器计算或重采样。
 * @typedef {Object} BallisticWindowRequest
 * @property {BallisticTargetInput[]} ballistics
 * @property {BallisticSatelliteDraft[]} satellites
 * @property {number} startOffsetSec
 * @property {number} stepSizeSec
 * @property {number} numCalculations
 * @property {number} targetSampleStepSec
 * @property {0 | 1} trajectoryPointOutput
 * @property {'TWO_BODY' | 'J2_SECULAR' | 'J2_NUMERICAL'} orbitModel
 */

/**
 * 原窗口摘要与原格式器字段，不从四锥角摘要逆推出标准矩形载荷。
 * @typedef {Object} VisibilityConstraintSummary
 * @property {string} payloadType
 * @property {number} maxDetectRangeKm
 * @property {number} sunExclusionAngleDeg
 * @property {number | null} simpleConeHalfAngleDeg
 * @property {number | null} halfConeAngleDeg
 * @property {number | null} innerConeAngleDeg
 * @property {number | null} outerConeAngleDeg
 */

/**
 * BallisticTimeWindow
 * @typedef {Object} BallisticTimeWindow
 * @property {string} startTime
 * @property {string} endTime
 * @property {number} startJ2000Sec
 * @property {number} endJ2000Sec
 * @property {number} durationSeconds
 */

/**
 * 窗口内真实轨迹点；经纬度度、高度米、两类秒及字面 UTC，不能用原文件点冒充。
 * @typedef {Object} BallisticTrajectoryPoint
 * @property {number} longitudeDeg
 * @property {number} latitudeDeg
 * @property {number} heightM
 * @property {number} absoluteTimeJ2000Sec
 * @property {string} absoluteTimeUtc
 * @property {number} relativeTimeSec
 * @property {string} sourceTrajectoryUtc
 * @property {FLIGHT_PHASE | null} [flightPhase]
 *   仅阶段约束结果带该字段：该点所属飞行阶段编码；目标未配置阶段参数时为 null。原始结果没有该字段。
 */

/**
 * 后端飞行阶段编码，与 FLIGHT_PHASE_LABELS 的键一致。
 * @typedef {'BOOST' | 'MIDCOURSE' | 'PRE_GLIDE' | 'GLIDE' | 'POST_GLIDE' | 'REENTRY'} FLIGHT_PHASE
 */

/**
 * BallisticVisibleArc
 * @typedef {Object} BallisticVisibleArc
 * 继承字段：BallisticTimeWindow。
 * @property {number} arcIndex
 * @property {string} payloadId
 * @property {string} payloadName
 * @property {string} payloadType
 * @property {number} pointCount
 * @property {BallisticTrajectoryPoint[]} trajectoryPoints
 * @property {'SURVEILLANCE_GUIDANCE' | 'FINE_TRACKING' | null} [cameraRole]
 *   仅阶段约束结果带该字段：实际参与阶段判定的相机角色；目标未配置阶段参数时仍给出解析出的角色。
 * @property {FLIGHT_PHASE[]} [flightPhases]
 *   仅阶段约束结果带该字段：弧段内按采样出现顺序去重的飞行阶段；目标未配置阶段参数时为空数组。
 */

/**
 * BallisticTargetArcs
 * @typedef {Object} BallisticTargetArcs
 * @property {string} targetId
 * @property {string} targetName
 * @property {string} payloadId
 * @property {string} payloadName
 * @property {string} payloadType
 * @property {BallisticVisibleArc[]} visibleArcs
 * @property {'SURVEILLANCE_GUIDANCE' | 'FINE_TRACKING' | null} [cameraRole] 仅阶段约束结果带该字段
 */

/**
 * BallisticPayloadResult
 * @typedef {Object} BallisticPayloadResult
 * @property {string} payloadId
 * @property {string} payloadName
 * @property {string} payloadType
 * @property {VisibilityConstraintSummary} visibilityConstraint
 * @property {BallisticTimeWindow | null} finalVisibleWindow
 * @property {BallisticTargetArcs[]} targets
 * @property {'SURVEILLANCE_GUIDANCE' | 'FINE_TRACKING' | null} [cameraRole] 仅阶段约束结果带该字段
 */

/**
 * BallisticSatelliteResult
 * @typedef {Object} BallisticSatelliteResult
 * @property {string} satelliteId
 * @property {string} satelliteName
 * @property {number} satelliteIndex
 * @property {BallisticTimeWindow | null} finalVisibleWindow
 * @property {BallisticPayloadResult[]} payloadResults
 */

/**
 * BallisticWindowSummary
 * @typedef {Object} BallisticWindowSummary
 * 继承字段：BallisticTimeWindow。
 * @property {string} satelliteId
 * @property {string} satelliteName
 * @property {number} satelliteIndex
 * @property {number} arcIndex
 * @property {string} payloadId
 * @property {string} payloadName
 * @property {string} payloadType
 * @property {number} pointCount
 * @property {'SURVEILLANCE_GUIDANCE' | 'FINE_TRACKING' | null} [cameraRole] 仅阶段约束结果带该字段
 * @property {FLIGHT_PHASE[]} [flightPhases] 仅阶段约束结果带该字段
 */

/**
 * BallisticTargetResult
 * @typedef {Object} BallisticTargetResult
 * @property {string} targetId
 * @property {string} targetName
 * @property {string} csvPath
 * @property {string} baseLaunchUTC
 * @property {string} launchUTC
 * @property {string} payloadType
 * @property {'BALLISTIC' | 'HYPERSONIC' | null} [targetType]
 *   仅阶段约束结果带该字段：该目标的类型；目标未配置阶段参数时为 null。
 * @property {number | null} [minimumAltitudeM]
 *   仅阶段约束结果带该字段：该目标的最低海拔高度门槛（米）；目标未配置阶段参数时为 null。
 * @property {number} launchTimeJ2000Sec
 * @property {BallisticTimeWindow | null} finalVisibleWindow
 * @property {BallisticWindowSummary[]} visibleWindows
 */

/**
 * 服务逐星逐载荷累计值直接显示，不对时间或点数去重重算。
 * @typedef {Object} BallisticOffsetResult
 * @property {number} offsetSecond
 * @property {string} launchTimeUtc
 * @property {number} launchTimeJ2000Sec
 * @property {string} payloadType
 * @property {VisibilityConstraintSummary} visibilityConstraint
 * @property {number} visibleArcCount
 * @property {number} visiblePointCount
 * @property {number} visibleDurationSec
 * @property {BallisticTimeWindow | null} finalVisibleWindow
 * @property {BallisticTargetResult[]} targets
 * @property {BallisticSatelliteResult[]} visibleSatellites
 */

/**
 * 同一载荷类型的完整候选及独立最优，并列时保留服务端返回的首项。
 * @typedef {Object} BallisticPayloadGroupResult
 * @property {string} payloadType
 * @property {BallisticOffsetResult | null} best
 * @property {BallisticOffsetResult[]} allResults
 */

/**
 * 地面/弹道窗口采用a.json结构，并列返回可选的阶段与海拔约束结果；空间目标继续使用原空间响应类型。
 * @typedef {Object} BallisticWindowResponse
 * @property {string} referenceUtc
 * @property {BallisticPayloadGroupResult[]} payloadResults
 *   原始几何/载荷可见窗口，不含任何阶段元数据字段，含义与引入阶段参数前一致。
 * @property {BallisticPayloadGroupResult[] | null} phasePayloadResults
 *   后端恒返回该字段：任一目标配置了目标类型等阶段参数时为按载荷类型分组的同构结果，各组独立重算 best/allResults，
 *   并附带 targetType、minimumAltitudeM、cameraRole、flightPhases、逐点 flightPhase 等元数据；
 *   未配置时为 null。多目标请求中未配置阶段参数的目标在其中的弧段与原始结果相同，只是上述元数据为 null。
 */
