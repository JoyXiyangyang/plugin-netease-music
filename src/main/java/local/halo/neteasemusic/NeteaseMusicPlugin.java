package local.halo.neteasemusic;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;
import run.halo.app.plugin.BasePlugin;
import run.halo.app.plugin.PluginContext;

@Component
@EnableScheduling
public class NeteaseMusicPlugin extends BasePlugin {
    private static final Logger log = LoggerFactory.getLogger(NeteaseMusicPlugin.class);

    public NeteaseMusicPlugin(PluginContext context) {
        super(context);
    }

    @Override
    public void start() {
        log.info("网易云音乐档案插件已启动");
    }

    @Override
    public void stop() {
        log.info("网易云音乐档案插件已停止");
    }
}
