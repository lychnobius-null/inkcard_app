package app.inkcard.template

import android.content.Context
import androidx.annotation.StringRes
import app.inkcard.R
import app.inkcard.data.TemplateDao
import app.inkcard.data.TemplateEntity
import app.inkcard.data.TemplateKind
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * A prompt template as shown to the user. Built-ins come from string resources (four languages); [id] is set when
 * the row exists in the database, i.e. a user template or an edited built-in ([modified]).
 */
data class Template(
    val id: Long?,
    val kind: TemplateKind,
    val name: String,
    val body: String,
    val builtInKey: String?,
) {
    val modified: Boolean get() = builtInKey != null && id != null

    /** Stable reference for selection state: survives edits and locale changes. */
    val ref: String get() = builtInKey?.let { "b:$it" } ?: "u:$id"
}

@Singleton
class TemplateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: TemplateDao,
) {
    private class BuiltIn(val key: String, val kind: TemplateKind, @StringRes val name: Int, @StringRes val body: Int)

    private val builtIns = listOf(
        BuiltIn("flat", TemplateKind.IMAGE, R.string.tpl_image_flat_name, R.string.tpl_image_flat_body),
        BuiltIn("layout", TemplateKind.HTML, R.string.tpl_html_layout_name, R.string.tpl_html_layout_body),
        BuiltIn("schedule", TemplateKind.HTML, R.string.tpl_html_schedule_name, R.string.tpl_html_schedule_body),
        BuiltIn(KEY_HTML_IMAGE_SUMMARY, TemplateKind.HTML, R.string.tpl_html_image_summary_name, R.string.tpl_html_image_summary_body),
    )

    fun observe(kind: TemplateKind): Flow<List<Template>> = dao.observe(kind).map { rows ->
        val overrides = rows.filter { it.builtInKey != null }.associateBy { it.builtInKey }
        val defaults = builtIns.filter { it.kind == kind }.map { b ->
            overrides[b.key]?.let { Template(it.id, kind, it.name, it.body, b.key) }
                ?: Template(null, kind, context.getString(b.name), context.getString(b.body), b.key)
        }
        defaults + rows.filter { it.builtInKey == null }.map { Template(it.id, kind, it.name, it.body, null) }
    }

    suspend fun byRef(kind: TemplateKind, ref: String?): Template {
        val list = observe(kind).first()
        return list.firstOrNull { it.ref == ref } ?: list.first()
    }

    /** Saves a new template ([t] null) or an edit; editing a built-in stores an override. */
    suspend fun save(kind: TemplateKind, t: Template?, name: String, body: String) {
        dao.upsert(
            TemplateEntity(
                id = t?.id ?: 0,
                kind = kind,
                name = name.trim(),
                body = body,
                builtInKey = t?.builtInKey,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** Deletes a user template, or restores a built-in to its default text. */
    suspend fun delete(t: Template) {
        val row = t.id?.let { dao.get(it) } ?: return
        dao.delete(row)
    }

    companion object {
        private const val KEY_HTML_IMAGE_SUMMARY = "image_summary"
        const val REF_HTML_IMAGE_SUMMARY = "b:$KEY_HTML_IMAGE_SUMMARY"
    }
}
