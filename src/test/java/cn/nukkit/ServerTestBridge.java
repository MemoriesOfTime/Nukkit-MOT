package cn.nukkit;

import cn.nukkit.lang.BaseLang;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.utils.MainLogger;
import cn.nukkit.utils.serverconfig.ServerConfig;
import org.objenesis.ObjenesisStd;

public final class ServerTestBridge {
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd();

    private ServerTestBridge() {}

    public static Server setInstance(Server server) {
        return Server.setInstanceForTesting(server);
    }

    public static Server createProbeServer() {
        ProbeServer server = OBJENESIS.newInstance(ProbeServer.class);
        server.mobAiEnabled = true;
        server.entityActivationRangeSquared = 6400;
        server.language = new BaseLang("eng");
        server.config = new ServerConfig();
        server.config.customBlockSettings().autoDownloadVanillaPalette(false);
        server.plugins = new PluginManager(server, null);
        return server;
    }

    private static final class ProbeServer extends Server {
        BaseLang language;
        ServerConfig config;
        PluginManager plugins;

        private ProbeServer() {
            super("", "", "", false, false);
        }

        @Override public boolean getAutoSave() { return false; }
        @Override public boolean isAutoCompactionEnabled() { return false; }
        @Override public MainLogger getLogger() { return MainLogger.getLogger(); }
        @Override public BaseLang getLanguage() { return language; }
        @Override public int getViewDistance() { return 4; }
        @Override public ServerConfig getServerConfig() { return config; }
        @Override public PluginManager getPluginManager() { return plugins; }
        @Override public boolean isPrimaryThread() { return true; }
        @Override public int getTick() { return 1; }
    }
}
