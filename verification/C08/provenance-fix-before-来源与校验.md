# C08合成目录验收夹具

全部为非生产合成数据。KEPLER和站点参数取既有DemoDataInitializer合成圆轨道/站点规则，目标相位30度。TLE轨道两行来自既有CatalogFileParserTest的54699样例，仅将NORAD改为99981并重算模10校验位，名称加C08前缀；仅测试格式，不代表真实卫星。XLSX由标准库生成最小OOXML真实ZIP工作簿，CSV含UTF-8 BOM、全字段引号和空comment，JSON明确null且省略country。

```json
{
  "c08-satellite-three.tle": {
    "bytes": 165,
    "sha256": "43ce973ed96524b8a51f19c03a699828e2bc395219093aa767714e45de758ce6"
  },
  "c08-satellite-two.tle": {
    "bytes": 142,
    "sha256": "58d8e70fe03653466a6d5ccef81843ce23750fd3ad492fea72f0362f24b31de8"
  },
  "c08-satellite.csv": {
    "bytes": 233,
    "sha256": "d14af5e66c1a2d58ec40289fc7281f1c1dacddbeec3a3b2f22a2f16cc6080bd6"
  },
  "c08-station.xlsx": {
    "bytes": 1519,
    "sha256": "12efe0f029bfa5e68cd2cfcaf958af52368a2a77f16974c18a665b948f98b4d9"
  },
  "c08-target.json": {
    "bytes": 471,
    "sha256": "09616579c5d84e029e93ddf659a10017d291d04c61bf4fa13fb9834ce8982a40"
  }
}
```

c08-clear.json 为同一合成目标的最小三态更新，只提供catalogKey与comment:null，其余字段省略保留。字节数 100，SHA256 `de367897046abc860cc53a177bc5d9b4562a7876d50eef522c0d38af5082cb19`。
