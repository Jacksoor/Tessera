package app.tessera.launcher.features.importer

import app.tessera.logic.neo.ImportedTabOrigin
import android.content.Context
import app.tessera.launcher.R
import app.tessera.logic.neo.ImportNote

/** Name for a drawer group the backup left untitled, by where it came from. */
fun untitledName(context: Context, origin: ImportedTabOrigin): String = context.getString(
    when (origin) {
        ImportedTabOrigin.DRAWER_FOLDER -> R.string.folder_default_name
        ImportedTabOrigin.PROTECTED_APPS -> R.string.import_tab_private_name
        ImportedTabOrigin.CUSTOM_TAB, ImportedTabOrigin.FLOWERPOT -> R.string.tab_default_name
    },
)

/** Words the import notes from :logic in the user's language. */
object ImportNotes {
    fun text(context: Context, note: ImportNote): String {
        val r = context.resources
        return when (note) {
            is ImportNote.UnknownContainer -> r.getQuantityString(R.plurals.import_note_unknown_container, note.count, note.count, note.container)
            is ImportNote.AppWithoutComponent -> context.getString(R.string.import_note_app_without_component, note.name)
            is ImportNote.ShortcutWithoutId -> context.getString(R.string.import_note_shortcut_without_id, note.name)
            is ImportNote.NestedFolder -> context.getString(R.string.import_note_nested_folder, note.name)
            is ImportNote.EmptyFolder -> context.getString(R.string.import_note_empty_folder, note.name)
            ImportNote.WidgetWithoutProvider -> context.getString(R.string.import_note_widget_without_provider)
            is ImportNote.AppPair -> context.getString(R.string.import_note_app_pair, note.name)
            is ImportNote.UnsupportedItem -> context.getString(R.string.import_note_unsupported_item, note.type, note.name)
            ImportNote.WidgetInDock -> context.getString(R.string.import_note_widget_in_dock)
            is ImportNote.OtherContainers -> r.getQuantityString(R.plurals.import_note_other_containers, note.count, note.count)
            ImportNote.UnreadableDrawerGroups -> context.getString(R.string.import_note_unreadable_groups)
            is ImportNote.LauncherAction -> context.getString(R.string.import_note_launcher_action, note.name)
            is ImportNote.NoRoomOnPage -> context.getString(R.string.import_note_no_room, note.name)
            is ImportNote.MovedToWholeCell -> r.getQuantityString(R.plurals.import_note_moved_to_whole_cell, note.count, note.count)
            is ImportNote.GridEnlarged -> context.getString(
                R.string.import_note_grid_enlarged,
                context.getString(R.string.grid_size, note.columns, note.rows),
                if (note.sourceColumns != null && note.sourceRows != null) context.getString(R.string.grid_size, note.sourceColumns, note.sourceRows) else "?",
            )
            is ImportNote.FurtherDockPages -> r.getQuantityString(R.plurals.import_note_further_dock_pages, note.count, note.count)
            is ImportNote.DrawerGroupsWithoutRow -> r.getQuantityString(R.plurals.import_note_groups_without_row, note.count, note.count)
        }
    }
}
