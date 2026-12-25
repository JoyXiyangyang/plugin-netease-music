import { definePlugin } from '@halo-dev/ui-shared'
import { markRaw } from 'vue'
import MusicIcon from '~icons/ri/album-line'

export default definePlugin({
  routes: [
    {
      parentName: 'Root',
      route: {
        path: '/netease-music',
        name: 'NeteaseMusicOverview',
        component: () => import('./views/HomeView.vue'),
        meta: {
          title: '网易云音乐档案',
          searchable: true,
          permissions: ['plugin:netease-music:manage'],
          menu: {
            name: '音乐档案',
            group: 'content',
            icon: markRaw(MusicIcon),
            priority: 50,
          },
        },
      },
    },
  ],
})
