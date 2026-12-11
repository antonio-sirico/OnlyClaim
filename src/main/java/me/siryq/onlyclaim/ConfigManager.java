package me.siryq.onlyclaim;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class ConfigManager {

    private static final String DEFAULT_LANG_FILE = "lang_it.yml";

    private final OnlyClaim plugin;
    private FileConfiguration langConfig;

    public ConfigManager(OnlyClaim plugin) {
        this.plugin = plugin;
        setupConfig();
        loadLanguage();
    }

    /**
     * Crea il config.yml se non esiste e aggiunge le opzioni nuove introdotte dagli aggiornamenti.
     */
    private void setupConfig() {
        plugin.saveDefaultConfig();
        mergeMissingConfigOptions();
    }

    /**
     * Aggiunge al config.yml del server le opzioni principali mancanti (es. rtp-cooldown).
     * Si controllano solo le chiavi di primo livello: gruppi o flag rimossi apposta
     * dal gestore del server non vengono rimessi.
     */
    private void mergeMissingConfigOptions() {
        FileConfiguration config = plugin.getConfig();
        if (config.getDefaults() == null) return;

        List<String> added = new ArrayList<>();
        for (String key : config.getDefaults().getKeys(false)) {
            if (config.contains(key, true)) continue;
            config.set(key, config.getDefaults().get(key));
            added.add(key);
        }

        if (added.isEmpty()) return;
        plugin.saveConfig();
        plugin.getLogger().info("Aggiunte " + added.size() + " nuove opzioni a config.yml: " + String.join(", ", added));
    }

    /**
     * Carica il file della lingua basandosi su quello impostato nel config.yml.
     */
    public void loadLanguage() {
        String langTag = plugin.getConfig().getString("language", "it");
        String fileName = "lang_" + langTag + ".yml";
        File langFile = new File(plugin.getDataFolder(), fileName);

        // Lingua non inclusa nel jar e non creata a mano: si torna all'italiano
        if (!langFile.exists() && plugin.getResource(fileName) == null) {
            plugin.getLogger().warning("File di lingua '" + fileName + "' non trovato, uso lang_it.yml");
            fileName = DEFAULT_LANG_FILE;
            langFile = new File(plugin.getDataFolder(), fileName);
        }

        if (!langFile.exists()) {
            plugin.saveResource(fileName, false);
        }
        langConfig = YamlConfiguration.loadConfiguration(langFile);

        mergeMissingKeys(langFile, fileName);
    }

    /**
     * Aggiunge al file di lingua sul server le chiavi nuove presenti nel jar
     * (introdotte dagli aggiornamenti del plugin), senza toccare quelle già personalizzate.
     */
    private void mergeMissingKeys(File langFile, String fileName) {
        InputStream resource = plugin.getResource(fileName);
        if (resource == null) return;

        YamlConfiguration defaults;
        try (Reader reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
            defaults = YamlConfiguration.loadConfiguration(reader);
        } catch (IOException e) {
            plugin.getLogger().warning("Impossibile leggere il file di lingua di default: " + e.getMessage());
            return;
        }

        List<String> added = new ArrayList<>();
        for (String key : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(key) || langConfig.contains(key)) continue;
            langConfig.set(key, defaults.get(key));
            added.add(key);
        }

        if (added.isEmpty()) return;

        try {
            langConfig.save(langFile);
            plugin.getLogger().info("Aggiunte " + added.size() + " nuove chiavi a " + fileName + ": " + String.join(", ", added));
        } catch (IOException e) {
            plugin.getLogger().warning("Impossibile aggiornare " + fileName + ": " + e.getMessage());
        }
    }

    /**
     * Ricarica tutti i file di configurazione (config.yml e lingua).
     */
    public void reloadAll() {
        // Ricarica il config.yml di Spigot/Bukkit
        plugin.reloadConfig();
        mergeMissingConfigOptions();
        // Ricarica il file della lingua specifico
        loadLanguage();
    }

    /**
     * Permesso admin definito in config.yml (admin-permission).
     */
    public String getAdminPermission() {
        return plugin.getConfig().getString("admin-permission", "onlyclaim.admin");
    }

    public boolean isAdmin(CommandSender sender) {
        return sender.hasPermission(getAdminPermission());
    }

    /**
     * Valore di default di una flag (sezione default-flags del config.yml).
     * Usato per tutti i claim che non hanno impostato quella flag con /oc flag.
     */
    public boolean getDefaultFlag(String flag) {
        return plugin.getConfig().getBoolean("default-flags." + flag, false);
    }

    /**
     * Recupera un messaggio colorato con prefisso.
     */
    public String getMessage(String path) {
        String prefix = getMessageRaw("prefix");
        String message = langConfig.getString(path, "§cMessaggio mancante: " + path);
        return color(prefix + message);
    }

    /**
     * Recupera una lista di messaggi colorati.
     */
    public List<String> getMessageList(String key) {
        List<String> lines = langConfig.getStringList(key);
        List<String> translated = new ArrayList<>();
        for (String line : lines) {
            translated.add(color(line));
        }
        return translated;
    }

    /**
     * Messaggio su più righe (es. lore degli oggetti): accetta sia una lista YAML
     * sia un testo unico con "\n" per andare a capo.
     */
    public List<String> getMessageLines(String key) {
        if (langConfig.isList(key)) return getMessageList(key);
        return new ArrayList<>(List.of(getMessageRaw(key).split("\n")));
    }

    /**
     * Recupera un messaggio colorato SENZA prefisso.
     */
    public String getMessageRaw(String path) {
        String message = langConfig.getString(path, "");
        return color(message);
    }

    /**
     * Utility per tradurre i codici colore '&'.
     */
    private String color(String text) {
        if (text == null) return "";
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    public FileConfiguration getLangConfig() {
        return langConfig;
    }
}