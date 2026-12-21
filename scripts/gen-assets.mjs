// 还原安卓工程需要的二进制文件：
// - App 图标以 base64 文本存放在 assets-b64/（GitHub 接口只能传文本）
// - gradle-wrapper.jar 若缺失，从 Gradle 官方仓库下载
import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { resolve, dirname } from 'node:path'

const root = resolve(import.meta.dirname, '..')

const icon = resolve(root, 'android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.jpg')
if (existsSync(dirname(icon))) {
  const b64 = readFileSync(resolve(root, 'assets-b64/ic_launcher.jpg.b64'), 'utf8').trim()
  writeFileSync(icon, Buffer.from(b64, 'base64'))
  console.log('restored android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.jpg')
} else {
  console.log('skip 图标（安卓工程尚未生成，先运行 npx cap add android）')
}

const jar = resolve(root, 'android/gradle/wrapper/gradle-wrapper.jar')
const props = resolve(root, 'android/gradle/wrapper/gradle-wrapper.properties')
if (existsSync(dirname(jar)) && !existsSync(jar)) {
  const version = readFileSync(props, 'utf8').match(/gradle-([\d.]+)-bin\.zip/)?.[1] ?? '8.11.1'
  const url = `https://raw.githubusercontent.com/gradle/gradle/v${version}/gradle/wrapper/gradle-wrapper.jar`
  console.log(`downloading gradle-wrapper.jar (${version})…`)
  const res = await fetch(url)
  if (!res.ok) throw new Error(`下载失败：${res.status}`)
  writeFileSync(jar, Buffer.from(await res.arrayBuffer()))
  console.log('restored android/gradle/wrapper/gradle-wrapper.jar')
} else if (existsSync(jar)) {
  console.log('gradle-wrapper.jar already present')
}
