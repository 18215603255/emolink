// 把 assets-b64/ 里的 base64 文本还原成安卓工程需要的二进制文件
// （GitHub 接口只能传文本，所以二进制资源以 base64 形式保存在仓库里）
import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { resolve, dirname } from 'node:path'

const root = resolve(import.meta.dirname, '..')
const targets = [
  ['assets-b64/ic_launcher.png.b64', 'android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png'],
  ['assets-b64/gradle-wrapper.jar.b64', 'android/gradle/wrapper/gradle-wrapper.jar'],
]

for (const [src, dest] of targets) {
  const out = resolve(root, dest)
  if (!existsSync(dirname(out))) {
    console.log(`skip ${dest}（安卓工程尚未生成，先运行 npx cap add android）`)
    continue
  }
  writeFileSync(out, Buffer.from(readFileSync(resolve(root, src), 'utf8').trim(), 'base64'))
  console.log(`restored ${dest}`)
}
