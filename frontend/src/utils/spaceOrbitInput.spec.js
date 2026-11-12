import { describe, expect, it } from 'vitest'
import { parseSpaceOrbitFile, SPACE_ORBIT_CSV_HEADER } from './spaceOrbitInput'

describe('空间窗口轨道文件合同', () => {
  it('读取 UTF-8 BOM、带逗号的名称和六根数 UTC', () => {
    const rows = parseSpaceOrbitFile('orbit.csv', `\uFEFF${SPACE_ORBIT_CSV_HEADER}\r\n"样例,目标",7278137,0,50,30,0,1,2026-07-01T10:00:00Z\r\n`)
    expect(rows).toEqual([{ name: '样例,目标', orbit: { modelType: 'KEPLER_6', semiMajorAxisM: 7278137,
      eccentricity: 0, inclinationDeg: 50, raanDeg: 30, argumentOfPerigeeDeg: 0,
      meanAnomalyDeg: 1, epochUtc: '2026-07-01T10:00:00Z' } }])
  })

  it('拒绝坏行，避免把半批轨道加入页面', () => {
    expect(() => parseSpaceOrbitFile('orbit.csv', `${SPACE_ORBIT_CSV_HEADER}\n样例,7278137,1,50,30,0,1,2026-07-01T10:00:00Z`))
      .toThrow('偏心率')
    expect(() => parseSpaceOrbitFile('orbit.csv', `${SPACE_ORBIT_CSV_HEADER}\n样例,7278137,0,50,30,0,1,2026-02-31T10:00:00Z`))
      .toThrow('历元')
  })

  it('TLE 成对保留原文，接受有标题和无标题记录', () => {
    const line1 = '1 00001U 00001A   26182.41666667  .00000000  00000-0  00000-0 0  9993'
    const line2 = '2 00001  50.0000  30.0000 0000000   0.0000  30.0000 14.00000000    09'
    const rows = parseSpaceOrbitFile('orbit.tle', `0 合成轨道\n${line1}\n${line2}\n${line1}\n${line2}`)
    expect(rows.map((row) => row.name)).toEqual(['合成轨道', 'TLE 00001'])
    expect(rows[1].orbit).toEqual({ modelType: 'TLE_SGP4', line1, line2 })
    expect(() => parseSpaceOrbitFile('orbit.txt', `0 不完整\n${line1}`)).toThrow('两行根数')
    expect(() => parseSpaceOrbitFile('orbit.tle', `${line1}\n${line2}\n${line1.slice(0, -1)}4\n${line2}`)).toThrow('第 2 组')
  })
})
