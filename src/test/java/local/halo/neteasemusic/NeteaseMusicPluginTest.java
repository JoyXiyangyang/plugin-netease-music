package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import run.halo.app.plugin.PluginContext;

class NeteaseMusicPluginTest {
    @Test
    void canRestartWithoutAnAccountOrNetworkConfiguration() {
        var context = PluginContext.builder().name("plugin-netease-music").build();
        var plugin = new NeteaseMusicPlugin(context);
        plugin.start();
        plugin.stop();
        plugin.start();
        plugin.stop();
        assertThat(plugin.getContext()).isSameAs(context);
    }

    @Test
    void manifestDeclaresTheSupportedBaselineAndPackagedLogo() {
        Map<String, Map<String, Object>> manifest = new Yaml().load(getClass().getResourceAsStream("/plugin.yaml"));
        assertThat(manifest.get("metadata")).containsEntry("name", "plugin-netease-music");
        var spec = manifest.get("spec");
        assertThat(spec).containsEntry("requires", ">=2.27.0").containsEntry("enabled", false);
        assertThat(getClass().getResource("/" + spec.get("logo"))).isNotNull();
    }
}
