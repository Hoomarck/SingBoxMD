package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Pure-JVM Android runtime configuration composer.
 *
 * Order is intentionally identical to Windows RuntimeConfigBuilder:
 * pre Mixin -> post Mixin -> kernel migrations -> placeholders/prune ->
 * x_outbound_order -> route/TUN/rules/API/cache/DNS/mixed/rule-set mapping.
 */
class RuntimeConfigBuilder {
    /**
     * Composes the config in memory and returns the exact UTF-8 JSON that
     * [build] would persist. Nothing is written by this method.
     *
     * When Mixin switches are enabled, non-null inline texts are used first;
     * otherwise <filesDir>/mixin_pre.json and mixin_post.json are read.
     */
    fun compose(
        profile: JsonObject,
        options: RuntimeConfigOptions,
        preMixinText: String? = null,
        postMixinText: String? = null,
    ): RuntimeConfigResult {
        val root = profile.toJValue() as JObject
        val notes = mutableListOf<String>()

        if (options.enablePreMixin) {
            applyMixinFile(
                root = root,
                text = preMixinText,
                file = options.filesDir.resolve(MixinMerger.PRE_FILE_NAME),
                prepend = true,
                label = "前置",
                notes = notes,
            )
        }
        if (options.enablePostMixin) {
            applyMixinFile(
                root = root,
                text = postMixinText,
                file = options.filesDir.resolve(MixinMerger.POST_FILE_NAME),
                prepend = false,
                label = "后置",
                notes = notes,
            )
        }

        KernelCompatMigrator.apply(root, options.kernelVersion, notes)
        PlaceholderExpander.applyExpansion(root, notes)
        PlaceholderExpander.applyOutboundOrderInPlace(root, notes)

        AndroidConfigProfile.ensureRouteBase(root, notes)
        AndroidConfigProfile.applyTun(root, options, notes)
        AndroidConfigProfile.ensureRouteRules(root, notes)
        val clash = AndroidConfigProfile.ensureClashApi(root, options.clashMode, notes)
        AndroidConfigProfile.applySelectorDefaults(root, options.lastSelectedNodes, notes)
        AndroidConfigProfile.ensureCacheFile(root, options, notes)
        AndroidConfigProfile.ensureDnsStrategy(root, options.enableIpv6, notes)
        val mixedPort = AndroidConfigProfile.ensureMixedInbound(root, options.localProxyEnabled, notes)
        AndroidConfigProfile.applyRuleSetPaths(root, options, notes)

        val config = root.toJsonElement() as JsonObject
        val json = root.toPrettyJson() + "\n"
        val target = options.filesDir.toAbsolutePath().normalize().resolve(AndroidConfigProfile.RUNTIME_CONFIG_FILE_NAME)
        return RuntimeConfigResult(
            path = target,
            config = config,
            json = json,
            notes = notes.toList(),
            clashController = clash.externalController,
            clashSecret = clash.secret,
            mixedPort = mixedPort,
        )
    }

    /** Convenience overload accepting the raw profile JSON (comments/trailing commas allowed). */
    fun compose(
        profileJson: String,
        options: RuntimeConfigOptions,
        preMixinText: String? = null,
        postMixinText: String? = null,
    ): RuntimeConfigResult = compose(parseConfig(profileJson), options, preMixinText, postMixinText)

    /** Composes and atomically writes <filesDir>/running_config.json. */
    fun build(
        profile: JsonObject,
        options: RuntimeConfigOptions,
        preMixinText: String? = null,
        postMixinText: String? = null,
    ): RuntimeConfigResult {
        val result = compose(profile, options, preMixinText, postMixinText)
        writeAtomically(result.path, result.json)
        return result
    }

    fun build(
        profileJson: String,
        options: RuntimeConfigOptions,
        preMixinText: String? = null,
        postMixinText: String? = null,
    ): RuntimeConfigResult = build(parseConfig(profileJson), options, preMixinText, postMixinText)

    /** Windows Build(sourceConfigPath, ...) equivalent. */
    fun buildFromFile(
        profilePath: Path,
        options: RuntimeConfigOptions,
        preMixinText: String? = null,
        postMixinText: String? = null,
    ): RuntimeConfigResult {
        val profile = parseConfig(Files.readString(profilePath, StandardCharsets.UTF_8))
        return build(profile, options, preMixinText, postMixinText)
    }

    fun parseConfig(text: String): JsonObject = parseJsonObject(text, "config")

    private fun applyMixinFile(
        root: JObject,
        text: String?,
        file: Path,
        prepend: Boolean,
        label: String,
        notes: MutableList<String>,
    ) {
        val raw = if (text != null) {
            text
        } else {
            if (!Files.isRegularFile(file)) {
                notes.add("未找到全局${label}拓展文件，已跳过（$file）")
                return
            }
            try {
                Files.readString(file, StandardCharsets.UTF_8)
            } catch (error: Exception) {
                notes.add("[警告] 全局${label}拓展读取失败，已跳过：${error.message}")
                return
            }
        }
        val mixin = try {
            MixinMerger.parse(raw, file.toString())
        } catch (error: Exception) {
            notes.add("[警告] 全局${label}拓展解析失败，已跳过：${error.message}")
            return
        }
        val mutableMixin = mixin.toJValue() as JObject
        if (mutableMixin.entries.isEmpty()) {
            notes.add("全局${label}拓展为空，已跳过")
            return
        }
        val changes = MixinMerger.apply(root, mutableMixin, prepend)
        notes.add(
            if (prepend) "已应用全局前置拓展（修改/新增 $changes 项）"
            else "已应用全局后置拓展（追加 $changes 项）",
        )
    }

    private fun writeAtomically(target: Path, json: String) {
        val parent = target.parent
        if (parent != null) Files.createDirectories(parent)
        val temp = target.resolveSibling(target.fileName.toString() + ".tmp")
        try {
            Files.writeString(
                temp,
                json,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    companion object {
        const val RUNTIME_CONFIG_FILE_NAME: String = "running_config.json"
    }
}
