package com.mindisle.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mindisle.app.data.model.AppSettings
import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.data.model.StoreRoot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mindisle_store")

class StoreRepo(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val KEY = stringPreferencesKey("store_root")

    val root: Flow<StoreRoot> = context.dataStore.data.map { p ->
        val raw = p[KEY]
        if (raw.isNullOrBlank()) StoreRoot()
        else runCatching { json.decodeFromString<StoreRoot>(raw) }.getOrElse { StoreRoot() }
    }

    private suspend fun mutate(block: (StoreRoot) -> StoreRoot) {
        context.dataStore.edit { p ->
            val raw = p[KEY]
            val current = if (raw.isNullOrBlank()) StoreRoot()
            else runCatching { json.decodeFromString<StoreRoot>(raw) }.getOrElse { StoreRoot() }
            p[KEY] = json.encodeToString(StoreRoot.serializer(), block(current))
        }
    }

    suspend fun snapshot(): StoreRoot = root.first()

    // ---- providers
    suspend fun saveProvider(p: Provider) = mutate { r ->
        val list = r.providers.toMutableList()
        val idx = list.indexOfFirst { it.id == p.id }
        if (idx >= 0) list[idx] = p else list.add(p)
        r.copy(providers = list)
    }

    suspend fun deleteProvider(id: String) = mutate { r ->
        r.copy(
            providers = r.providers.filterNot { it.id == id },
            settings = r.settings.let { s ->
                if (s.defaultProviderId == id) s.copy(defaultProviderId = "", defaultModelId = "") else s
            }
        )
    }

    // ---- roles
    suspend fun saveRole(role: Role) = mutate { r ->
        val list = r.roles.toMutableList()
        val idx = list.indexOfFirst { it.id == role.id }
        if (idx >= 0) list[idx] = role else list.add(role)
        r.copy(roles = list)
    }

    suspend fun deleteRole(id: String) = mutate { r ->
        r.copy(roles = r.roles.filterNot { it.id == id && !it.builtIn })
    }

    suspend fun ensureRoles(seed: List<Role>) = mutate { r ->
        if (r.roles.isEmpty()) r.copy(roles = seed) else r
    }

    // ---- skills
    suspend fun saveSkill(skill: Skill) = mutate { r ->
        val list = r.skills.toMutableList()
        val idx = list.indexOfFirst { it.id == skill.id }
        if (idx >= 0) list[idx] = skill else list.add(skill)
        r.copy(skills = list)
    }

    suspend fun deleteSkill(id: String) = mutate { r ->
        r.copy(skills = r.skills.filterNot { it.id == id && !it.builtIn })
    }

    suspend fun ensureSkills(seed: List<Skill>) = mutate { r ->
        if (r.skills.isEmpty()) r.copy(skills = seed)
        else {
            // 补齐新增的内置技能（按 name 去重），并同步内置内容更新
            val existingNames = r.skills.map { it.name }.toSet()
            val merged = r.skills.map { cur ->
                val fresh = seed.firstOrNull { it.name == cur.name && it.builtIn }
                if (fresh != null && cur.builtIn) cur.copy(
                    prompt = fresh.prompt,
                    description = fresh.description,
                    triggers = fresh.triggers,
                    category = fresh.category,
                    // 冲突关系是后加的字段，老数据里是空列表，不同步的话冲突检测对老用户永远不生效
                    conflictsWith = fresh.conflictsWith
                ) else cur
            }.toMutableList()
            seed.filter { it.name !in existingNames }.forEach { merged.add(it) }
            r.copy(skills = merged)
        }
    }

    // ---- settings
    suspend fun saveSettings(s: AppSettings) = mutate { it.copy(settings = s) }

    suspend fun clearAll() = mutate { StoreRoot() }
}
