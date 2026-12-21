import { createApp } from 'vue'
import { createRouter, createWebHashHistory } from 'vue-router'
import App from './App.vue'
import Gallery from './views/Gallery.vue'
import Detail from './views/Detail.vue'
import Settings from './views/Settings.vue'
import Crop from './views/Crop.vue'
import './style.css'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: Gallery },
    { path: '/detail/:id', component: Detail, props: true },
    { path: '/crop/:id', component: Crop, props: true },
    { path: '/settings', component: Settings },
  ],
})

createApp(App).use(router).mount('#app')
