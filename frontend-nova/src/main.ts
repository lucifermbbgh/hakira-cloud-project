import { createPinia } from 'pinia'
import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import '@/design-system/tokens.css'
import '@/design-system/themes.css'
import '@/design-system/motion.css'
import '@/assets/main.css'
import '@/assets/archive.css'

import App from '@/App.vue'
import router from '@/router'
import { useThemeStore } from '@/stores/theme'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)
useThemeStore()
app.use(router)
app.use(ElementPlus)
app.mount('#app')
