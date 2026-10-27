"""通过Playwright CLI运行已保存的浏览器验收代码，双流由公共命令驱动记录。"""
from pathlib import Path
import sys
from run_command import run, ROOT
code=(ROOT/sys.argv[2]).read_text(encoding='utf-8')
sys.exit(run(sys.argv[1],['C:/Program Files/nodejs/node.exe','C:/Users/Administrator/AppData/Local/npm-cache/_npx/31e32ef8478fbf80/node_modules/@playwright/cli/playwright-cli.js','-s=c08','run-code',code]))
