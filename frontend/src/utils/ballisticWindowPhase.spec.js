import { describe, expect, it } from 'vitest'
import {
  validateTargetPhaseInput,
  validateWindowRequest,
  formatCameraRoleLabel,
  formatFlightPhasesLabel,
  applyReferenceOrbit,
} from './ballisticWindow'
import { createDefaultPayload } from './standardPayload'

/** 阶段参数提交校验与结果标签；期望来自后端 TargetPhaseConfig 校验规则和用户口径，不由待测实现产生。 */
describe('目标阶段参数校验与标签', () => {
  const ballistic = {
    targetId: 'T1',
    targetName: '甲',
    csvPath: 'https://example.org/a.csv',
    baseLaunchUTC: '2026/07/01 07:57:10.000',
  }
  const hypersonic = {
    ...ballistic,
    targetType: 'HYPERSONIC',
    boostDurationSec: 120,
    glideStartSec: 300,
    glideEndSec: 550,
    reentryStartSec: 700,
    minimumAltitudeM: 30000,
  }

  it('未填任何阶段字段时视为不启用阶段约束，不产生错误', () => {
    expect(validateTargetPhaseInput(ballistic)).toEqual([])
    expect(validateTargetPhaseInput({ ...ballistic, boostDurationSec: undefined, minimumAltitudeM: undefined })).toEqual([])
  })

  it('弹道目标完整参数通过；允许零助推、再入等于助推以及零与负海拔', () => {
    expect(
      validateTargetPhaseInput({
        ...ballistic,
        targetType: 'BALLISTIC',
        boostDurationSec: 0,
        reentryStartSec: 0,
        minimumAltitudeM: -5.5,
      }),
    ).toEqual([])
    expect(
      validateTargetPhaseInput({
        ...ballistic,
        targetType: 'BALLISTIC',
        boostDurationSec: 120,
        reentryStartSec: 120,
        minimumAltitudeM: 0,
      }),
    ).toEqual([])
  })

  it('类型非法或缺失、阶段秒数与海拔非法时给出对应中文错误', () => {
    expect(validateTargetPhaseInput({ ...ballistic, boostDurationSec: 1 })).toEqual(['目标类型必须为弹道或高超'])
    expect(validateTargetPhaseInput({ ...ballistic, targetType: 'UNKNOWN', boostDurationSec: 1 })).toEqual([
      '目标类型必须为弹道或高超',
    ])
    const missing = validateTargetPhaseInput({ ...ballistic, targetType: 'BALLISTIC' }).join('；')
    for (const word of ['助推时长', '再入开始时刻', '最低海拔高度']) expect(missing).toContain(word)
    expect(
      validateTargetPhaseInput({
        ...ballistic,
        targetType: 'BALLISTIC',
        boostDurationSec: -1,
        reentryStartSec: Infinity,
        minimumAltitudeM: NaN,
      }).length,
    ).toBe(3)
    expect(
      validateTargetPhaseInput({
        ...ballistic,
        targetType: 'BALLISTIC',
        boostDurationSec: '120',
        reentryStartSec: 200,
        minimumAltitudeM: 0,
      }),
    ).toEqual(['助推时长必须为非负有限秒数'])
  })

  it('弹道目标不接受滑翔字段，再入不得早于助推结束', () => {
    expect(
      validateTargetPhaseInput({
        ...ballistic,
        targetType: 'BALLISTIC',
        boostDurationSec: 2,
        glideStartSec: 1,
        reentryStartSec: 3,
        minimumAltitudeM: 0,
      }),
    ).toEqual(['弹道目标不支持滑翔段参数'])
    expect(
      validateTargetPhaseInput({ ...ballistic, targetType: 'BALLISTIC', boostDurationSec: 2, reentryStartSec: 1, minimumAltitudeM: 0 }),
    ).toEqual(['再入开始不得早于助推结束'])
  })

  it('高超目标要求滑翔起止且顺序为 助推结束<=滑翔开始<滑翔结束<=再入开始', () => {
    expect(validateTargetPhaseInput(hypersonic)).toEqual([])
    expect(validateTargetPhaseInput({ ...hypersonic, glideStartSec: 120, reentryStartSec: 550 })).toEqual([])
    expect(validateTargetPhaseInput({ ...hypersonic, glideStartSec: undefined, glideEndSec: undefined })).toEqual([
      '滑翔开始时刻必须为非负有限秒数',
      '滑翔结束时刻必须为非负有限秒数',
    ])
    expect(validateTargetPhaseInput({ ...hypersonic, glideStartSec: 100 })).toEqual(['滑翔开始不得早于助推结束'])
    expect(validateTargetPhaseInput({ ...hypersonic, glideEndSec: 300 })).toEqual(['滑翔结束须晚于滑翔开始'])
    expect(validateTargetPhaseInput({ ...hypersonic, reentryStartSec: 400 })).toEqual(['再入开始不得早于滑翔结束'])
  })

  it('窗口请求校验把阶段错误定位到目标名，并拒绝非法相机角色编码', () => {
    const value = {
      ballistics: [
        { ...ballistic, targetType: 'BALLISTIC', boostDurationSec: 2, reentryStartSec: 1, minimumAltitudeM: 0 },
      ],
      satellites: [
        {
          satelliteId: 'S1',
          name: '星甲',
          ...applyReferenceOrbit(),
          payloads: [
            { payloadId: 'P1', payloadName: '载荷甲', cameraRole: 'SURVEILLANCE_GUIDANCE', ...createDefaultPayload() },
          ],
        },
      ],
      startOffsetSec: 0,
      stepSizeSec: 10,
      numCalculations: 3,
      targetSampleStepSec: 1,
      trajectoryPointOutput: 1,
      orbitModel: 'J2_NUMERICAL',
    }
    expect(validateWindowRequest(value)).toEqual(['目标甲：再入开始不得早于助推结束'])
    value.ballistics[0].reentryStartSec = 3
    expect(validateWindowRequest(value)).toEqual([])
    value.satellites[0].payloads[0].cameraRole = 'FINE_TRACKING'
    expect(validateWindowRequest(value)).toEqual([])
    value.satellites[0].payloads[0].cameraRole = 'BAD_ROLE'
    expect(validateWindowRequest(value)).toEqual(['卫星星甲/载荷载荷甲：相机角色必须为监视引导或精跟'])
    value.satellites[0].payloads[0].cameraRole = ''
    expect(validateWindowRequest(value)).toEqual([])
    // 卡片草稿错误与请求级校验重复时只保留一条
    value.ballistics[0].reentryStartSec = 1
    expect(validateWindowRequest(value, new Set(), ['目标甲：再入开始不得早于助推结束'])).toEqual([
      '目标甲：再入开始不得早于助推结束',
    ])
  })

  it('相机角色与飞行阶段标签和后端编码一一对应', () => {
    expect(formatCameraRoleLabel('SURVEILLANCE_GUIDANCE', 'GROUND')).toBe('对地监视引导')
    expect(formatCameraRoleLabel('FINE_TRACKING', 'GROUND')).toBe('对地精跟')
    expect(formatCameraRoleLabel('SURVEILLANCE_GUIDANCE', 'SPACE')).toBe('对空监视')
    expect(formatCameraRoleLabel('FINE_TRACKING', 'SPACE')).toBe('对空精跟')
    expect(formatCameraRoleLabel('FINE_TRACKING', '对地监视')).toBe('精跟')
    expect(formatCameraRoleLabel('UNKNOWN_ROLE', 'GROUND')).toBe('对地UNKNOWN_ROLE')
    expect(formatCameraRoleLabel(null, 'GROUND')).toBe('')
    expect(formatCameraRoleLabel(undefined)).toBe('')
    expect(formatFlightPhasesLabel(['BOOST', 'MIDCOURSE', 'REENTRY'])).toBe('助推段 → 关机后自由段 → 再入段')
    expect(formatFlightPhasesLabel(['PRE_GLIDE', 'GLIDE', 'POST_GLIDE'])).toBe(
      '滑翔前过渡段 → 滑翔段 → 滑翔后间隔段',
    )
    expect(formatFlightPhasesLabel(['NEW_PHASE'])).toBe('NEW_PHASE')
    expect(formatFlightPhasesLabel([])).toBe('')
    expect(formatFlightPhasesLabel(undefined)).toBe('')
  })
})
