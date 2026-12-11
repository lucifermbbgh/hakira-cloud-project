# 源模板（用户提供）

本目录保留用户提供的原始文件：

- 量化交易公司三大报表模板.xlsx

它是**源文件**，不是系统运行模板。

系统运行模板在：

file/report-templates/quant-cas-v1/

两者关系：

| 文件 | 用途 |
|------|------|
| 本目录源文件 | 需求依据/对照基准，不直接参与系统渲染 |
| file/report-templates/quant-cas-v1/template.xlsx | 系统模板：可见 4 个法定 Sheet + 隐藏 _meta/_cells |
| accounts.csv / lines.csv / manifest.json | 科目、行次、单元格映射 |

> 2026-12-11 修正：此前清理时误删了本目录源文件，现已恢复。旧的自造样例（report-enhancement-example.xlsx 等）已删除，不再作为模板。

系统模板的 4 个可见 Sheet 与原文件保持同样版式；系统化内容放在隐藏 Sheet 和配套 CSV/JSON 中，因此打开后看起来一样，但文件内已包含模板 ID、版本、单元格映射。
