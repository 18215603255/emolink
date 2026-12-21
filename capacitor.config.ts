import type { CapacitorConfig } from '@capacitor/cli'

const config: CapacitorConfig = {
  appId: 'com.emolink.app',
  appName: 'Emolink',
  webDir: 'dist',
  android: {
    allowMixedContent: false,
  },
}

export default config
