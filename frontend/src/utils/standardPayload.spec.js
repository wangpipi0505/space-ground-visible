import { describe, expect, it } from 'vitest'
import { createDefaultPayload, standardPayloadFields, validateStandardPayload } from './standardPayload'
/** 期望来源为 T20 冻结协议，包含每个数值边界与 sentinel，不从待测逻辑生成期望。 */
describe('统一标准载荷边界', () => {
  it('保留十字段、双null、SPACE零负一及startup负一原值', () => {
    const payload = {
      ...createDefaultPayload(),
      azimuthMinDeg: null,
      azimuthMaxDeg: null,
      elevationMinDeg: null,
      elevationMaxDeg: null,
      angleRateDegPerSec: -1,
      startupAngleRateDegPerSec: -1,
    }
    expect(validateStandardPayload(payload)).toEqual([])
    expect(standardPayloadFields({ ...payload, payloadId: '不应进入标准对象' })).toEqual(payload)
    expect(Object.keys(standardPayloadFields(payload))).toHaveLength(10)
    expect(validateStandardPayload({ ...payload, angleRateDegPerSec: 0, maxDistanceKm: 0 })).toEqual([])
    expect(
      validateStandardPayload({
        ...createDefaultPayload('GROUND'),
        elevationMinDeg: -91,
        elevationMaxDeg: 90,
        angleRateDegPerSec: 0,
      }),
    ).toEqual([])
    for (const startup of [null, -1, 0, 0.1])
      expect(validateStandardPayload({ ...payload, startupAngleRateDegPerSec: startup })).toEqual([])
  })
  it('拒绝所有非有限、缺必填、单端空和倒置跨字段', () => {
    const base = createDefaultPayload()
    const invalid = [
      { minDistanceKm: -1 },
      { maxDistanceKm: -1 },
      { maxDistanceKm: 1000 },
      { minDistanceKm: 1e308 },
      { maxDistanceKm: 1e308 },
      { azimuthMinDeg: null },
      { azimuthMaxDeg: null },
      { azimuthMinDeg: -1 },
      { azimuthMinDeg: 270 },
      { azimuthMaxDeg: 361 },
      { elevationMinDeg: -91 },
      { elevationMaxDeg: 91 },
      { elevationMaxDeg: -4 },
      { elevationMaxDeg: null },
      { angleRateDegPerSec: -0.5 },
      { sunAvoidHalfAngleDeg: -1 },
      { sunAvoidHalfAngleDeg: 181 },
      { startupAngleRateDegPerSec: -0.5 },
    ]
    for (const change of invalid) expect(validateStandardPayload({ ...base, ...change }).length).toBeGreaterThan(0)
    for (const field of [
      'minDistanceKm',
      'maxDistanceKm',
      'azimuthMinDeg',
      'azimuthMaxDeg',
      'elevationMinDeg',
      'elevationMaxDeg',
      'angleRateDegPerSec',
      'sunAvoidHalfAngleDeg',
      'startupAngleRateDegPerSec',
    ]) {
      for (const value of [NaN, Infinity, -Infinity])
        expect(validateStandardPayload({ ...base, [field]: value }).length).toBeGreaterThan(0)
    }
    for (const field of ['minDistanceKm', 'maxDistanceKm', 'angleRateDegPerSec', 'sunAvoidHalfAngleDeg']) {
      expect(validateStandardPayload({ ...base, [field]: null }).length).toBeGreaterThan(0)
    }
    expect(
      validateStandardPayload({ ...createDefaultPayload('GROUND'), angleRateDegPerSec: -1 }).length,
    ).toBeGreaterThan(0)
    expect(
      validateStandardPayload({ ...createDefaultPayload('GROUND'), elevationMinDeg: -91.1 }).length,
    ).toBeGreaterThan(0)
  })
  // A5/T34 方位窗口语义定稿：左开右闭 (min, max]、支持跨 0° 环绕；360 归一化为 0；
  // 归一化后上下限相等（零宽/全周歧义）拒绝；俯仰窗口闭区间规则不变。
  it('方位环绕区间合法、等值拒绝且360归一化为0', () => {
    const base = createDefaultPayload()
    // 下限大于上限表示跨 0° 环绕窗口（如 330→30），合法。
    expect(validateStandardPayload({ ...base, azimuthMinDeg: 330, azimuthMaxDeg: 30 })).toEqual([])
    // 360 归一化为 0：360→10 等同于 0→10，合法。
    expect(validateStandardPayload({ ...base, azimuthMinDeg: 360, azimuthMaxDeg: 10 })).toEqual([])
    // 归一化后上下限相等：直接相等与 360/0 组合（全周歧义）都拒绝。
    for (const [min, max] of [[90, 90], [360, 0], [0, 360]]) {
      const errors = validateStandardPayload({ ...base, azimuthMinDeg: min, azimuthMaxDeg: max })
      expect(errors.length).toBeGreaterThan(0)
      expect(errors[0]).toContain('归一化后相等')
    }
    // 俯仰窗口闭区间不变：下限等于上限仍按原倒置规则拒绝。
    expect(validateStandardPayload({ ...base, elevationMinDeg: 10, elevationMaxDeg: 10 }).length).toBeGreaterThan(0)
  })
})
