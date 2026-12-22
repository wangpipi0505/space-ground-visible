import { describe, expect, it } from 'vitest'
import { createDefaultPayload, standardPayloadFields, validateStandardPayload } from './standardPayload'
/** 指向约束按模式二选一，只校验当前模式实际使用的参数。 */
describe('标准载荷动态指向模式边界', () => {
  it('保留十二字段与原有零负一哨兵，默认 SPACE 为姿态范围、GROUND 为视场锥', () => {
    const payload = {
      ...createDefaultPayload(),
      angleRateDegPerSec: -1,
      startupAngleRateDegPerSec: -1,
    }
    expect(payload.pointingMode).toBe('ATTITUDE_WINDOW')
    expect(payload.fovHalfAngleDeg).toBeNull()
    expect(createDefaultPayload('GROUND').pointingMode).toBe('FOV_CONE')
    expect(createDefaultPayload('GROUND').fovHalfAngleDeg).toBe(57.5)
    expect(validateStandardPayload(payload)).toEqual([])
    expect(standardPayloadFields({ ...payload, payloadId: '不应进入标准对象' })).toEqual(payload)
    expect(Object.keys(standardPayloadFields(payload))).toHaveLength(12)
    expect(validateStandardPayload({ ...payload, angleRateDegPerSec: 0, maxDistanceKm: 0 })).toEqual([])
    expect(validateStandardPayload({ ...createDefaultPayload('GROUND'), angleRateDegPerSec: 0 })).toEqual([])
    for (const startup of [null, -1, 0, 0.1])
      expect(validateStandardPayload({ ...payload, startupAngleRateDegPerSec: startup })).toEqual([])
  })
  it('姿态范围允许四端全空，并拒绝非法窗口/非有限值与哨兵', () => {
    const base = createDefaultPayload()
    expect(validateStandardPayload({ ...base, pointingMode: 'ATTITUDE_WINDOW', fovHalfAngleDeg: null,
      azimuthMinDeg: null, azimuthMaxDeg: null, elevationMinDeg: null, elevationMaxDeg: null })).toEqual([])
    const invalid = [
      { minDistanceKm: -1 }, { maxDistanceKm: -1 }, { maxDistanceKm: 1000 },
      { minDistanceKm: 1e308 }, { maxDistanceKm: 1e308 },
      { azimuthMinDeg: null }, { azimuthMaxDeg: null }, { azimuthMinDeg: -1 },
      { azimuthMinDeg: 270 }, { azimuthMaxDeg: 361 }, { elevationMinDeg: -91 },
      { elevationMaxDeg: 91 }, { elevationMaxDeg: -4 }, { elevationMaxDeg: null },
      { angleRateDegPerSec: -0.5 }, { sunAvoidHalfAngleDeg: -1 }, { sunAvoidHalfAngleDeg: 181 },
      { startupAngleRateDegPerSec: -0.5 }, { fovHalfAngleDeg: 120 },
    ]
    for (const change of invalid) expect(validateStandardPayload({ ...base, ...change }).length).toBeGreaterThan(0)
    for (const field of ['minDistanceKm', 'maxDistanceKm', 'azimuthMinDeg', 'azimuthMaxDeg',
      'elevationMinDeg', 'elevationMaxDeg', 'angleRateDegPerSec', 'sunAvoidHalfAngleDeg', 'startupAngleRateDegPerSec']) {
      for (const value of [NaN, Infinity, -Infinity])
        expect(validateStandardPayload({ ...base, [field]: value }).length).toBeGreaterThan(0)
    }
    for (const field of ['minDistanceKm', 'maxDistanceKm', 'angleRateDegPerSec', 'sunAvoidHalfAngleDeg'])
      expect(validateStandardPayload({ ...base, [field]: null }).length).toBeGreaterThan(0)
    expect(validateStandardPayload({ ...createDefaultPayload('GROUND'), angleRateDegPerSec: -1 }).length).toBeGreaterThan(0)
    expect(validateStandardPayload({ ...createDefaultPayload('GROUND'), elevationMinDeg: -91.1 }).length).toBeGreaterThan(0)
  })
  it('视场锥模式只校验视场锥半角，边界0/负数/超180/非有限拒绝、等于180通过', () => {
    const cone = { ...createDefaultPayload(), pointingMode: 'FOV_CONE', azimuthMinDeg: null,
      azimuthMaxDeg: null, elevationMinDeg: null, elevationMaxDeg: null, fovHalfAngleDeg: 57.5 }
    expect(validateStandardPayload(cone)).toEqual([])
    expect(validateStandardPayload({ ...cone, fovHalfAngleDeg: 180 })).toEqual([])
    for (const value of [null, 0, -1, 180.1, NaN, Infinity]) expect(validateStandardPayload({ ...cone, fovHalfAngleDeg: value }).length).toBeGreaterThan(0)
    expect(validateStandardPayload({ ...cone, azimuthMinDeg: 10, azimuthMaxDeg: 20 }).length).toBeGreaterThan(0)
    expect(validateStandardPayload({ ...createDefaultPayload(), pointingMode: null }).length).toBeGreaterThan(0)
  })
})
