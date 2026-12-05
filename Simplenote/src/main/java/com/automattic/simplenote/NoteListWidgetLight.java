package com.automattic.simplenote;

import static com.automattic.simplenote.analytics.AnalyticsTracker.CATEGORY_WIDGET;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.NOTE_LIST_WIDGET_BUTTON_TAPPED;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.NOTE_LIST_WIDGET_DELETED;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.NOTE_LIST_WIDGET_FIRST_ADDED;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.NOTE_LIST_WIDGET_LAST_DELETED;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.NOTE_LIST_WIDGET_SIGN_IN_TAPPED;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.NOTE_LIST_WIDGET_TAPPED;
import static com.automattic.simplenote.utils.WidgetUtils.MINIMUM_HEIGHT_FOR_BUTTON;
import static com.automattic.simplenote.utils.WidgetUtils.MINIMUM_WIDTH_FOR_BUTTON;
import static com.automattic.simplenote.utils.WidgetUtils.getNoteListWidgetButtonPendingIntent;
import static com.automattic.simplenote.utils.WidgetUtils.getNoteListWidgetLayoutPendingIntent;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import com.automattic.simplenote.analytics.AnalyticsTracker;
import com.automattic.simplenote.di.AppEntryPoint;
import com.automattic.simplenote.models.Note;
import com.automattic.simplenote.repositories.NoteQueryResult;
import com.automattic.simplenote.repositories.NotesRepository;
import com.automattic.simplenote.utils.PrefUtils;
import com.simperium.Simperium;
import com.simperium.client.Bucket.ObjectCursor;
import com.simperium.client.User;

import dagger.hilt.android.EntryPointAccessors;

public class NoteListWidgetLight extends AppWidgetProvider {
    public static final String KEY_LIST_WIDGET_IDS_LIGHT = "key_list_widget_ids_light";

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager, int appWidgetId, Bundle newOptions) {
        RemoteViews views = new RemoteViews(context.getPackageName(), PrefUtils.getLayoutWidgetList(context, true));

        Simperium simperium = EntryPointAccessors
                .fromApplication(context.getApplicationContext(), AppEntryPoint.class)
                .simperium();
        if (simperium.getUser().getStatus().equals(User.Status.AUTHORIZED)) {
            resizeWidget(context, newOptions, views);
        }

        appWidgetManager.partiallyUpdateAppWidget(appWidgetId, views);
    }

    @Override
    public void onDeleted(Context context, int[] appWidgetIds) {
        AnalyticsTracker.track(
            NOTE_LIST_WIDGET_DELETED,
            CATEGORY_WIDGET,
            "note_list_widget_deleted"
        );
    }

    @Override
    public void onEnabled(Context context) {
        AnalyticsTracker.track(
            NOTE_LIST_WIDGET_FIRST_ADDED,
            CATEGORY_WIDGET,
            "note_list_widget_first_added"
        );
    }

    @Override
    public void onDisabled(Context context) {
        AnalyticsTracker.track(
            NOTE_LIST_WIDGET_LAST_DELETED,
            CATEGORY_WIDGET,
            "note_list_widget_last_deleted"
        );
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent.getExtras() != null && intent.hasExtra(KEY_LIST_WIDGET_IDS_LIGHT)) {
            int[] ids = intent.getExtras().getIntArray(KEY_LIST_WIDGET_IDS_LIGHT);
            this.onUpdate(context, AppWidgetManager.getInstance(context), ids);
        } else {
            super.onReceive(context, intent);
        }
    }

    @Override
    public void onUpdate(final Context context, final AppWidgetManager appWidgetManager, final int[] appWidgetIds) {
        // The note-count query behind each update ran synchronously on Main; goAsync keeps the
        // broadcast alive while the whole update runs on IO instead.
        final PendingResult pendingResult = goAsync();
        WidgetStreams.runAsync(pendingResult, () -> {
            for (int appWidgetId : appWidgetIds) {
                Bundle appWidgetOptions = appWidgetManager.getAppWidgetOptions(appWidgetId);
                updateWidget(context, appWidgetManager, appWidgetId, appWidgetOptions);
            }
        });
    }

    private void resizeWidget(Context context, Bundle appWidgetOptions, RemoteViews views) {
        // Show/Hide add button based on widget height and width
        if (appWidgetOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) > MINIMUM_HEIGHT_FOR_BUTTON &&
            appWidgetOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) > MINIMUM_WIDTH_FOR_BUTTON) {
            views.setViewPadding(R.id.widget_list, 0, 0, 0, context.getResources().getDimensionPixelSize(R.dimen.note_list_item_padding_bottom_button_widget));
            views.setViewVisibility(R.id.widget_button, View.VISIBLE);
        } else {
            views.setViewPadding(R.id.widget_list, 0, 0, 0, 0);
            views.setViewVisibility(R.id.widget_button, View.GONE);
        }
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    private void updateWidget(Context context, AppWidgetManager appWidgetManager, int appWidgetId, Bundle appWidgetOptions) {
        RemoteViews views = new RemoteViews(context.getPackageName(), PrefUtils.getLayoutWidgetList(context, true));
        resizeWidget(context, appWidgetOptions, views);

        // Verify user authentication
        Simperium simperium = EntryPointAccessors
                .fromApplication(context.getApplicationContext(), AppEntryPoint.class)
                .simperium();
        User user = simperium.getUser();

        if (user.getStatus().equals(User.Status.NOT_AUTHORIZED)) {
            // Create intent to navigate to notes activity which redirects to login on widget click
            views.setOnClickPendingIntent(
                R.id.widget_layout,
                getNoteListWidgetLayoutPendingIntent(context, appWidgetId, NOTE_LIST_WIDGET_SIGN_IN_TAPPED)
            );

            // Reset intent to navigate to note editor on note list add button click to navigate to notes activity, which redirects to login/signup
            views.setOnClickPendingIntent(
                R.id.widget_button,
                getNoteListWidgetButtonPendingIntent(context, appWidgetId, null)
            );

            views.setTextViewText(R.id.widget_text, context.getResources().getString(R.string.log_in_use_widget));
            views.setTextColor(R.id.widget_text, context.getResources().getColor(R.color.text_title_light, context.getTheme()));
            views.setViewVisibility(R.id.widget_text, View.VISIBLE);
            views.setViewVisibility(R.id.widget_list, View.GONE);
            views.setViewVisibility(R.id.widget_button, View.GONE);
        } else {
            NotesRepository repository = WidgetStreams.notesRepository(context);
            NoteQueryResult result =
                WidgetStreams.searchBlocking(repository, WidgetStreams.widgetListRequest(context));
            boolean hasNotes = false;

            if (result instanceof NoteQueryResult.Notes) {
                ObjectCursor<Note> cursor = ((NoteQueryResult.Notes) result).getCursor();
                try {
                    hasNotes = cursor.getCount() > 0;
                } finally {
                    cursor.close();
                }
            }

            if (hasNotes) {
                // Create intent to navigate to notes activity on widget click while loading
                views.setOnClickPendingIntent(
                    R.id.widget_layout,
                    getNoteListWidgetLayoutPendingIntent(context, appWidgetId, NOTE_LIST_WIDGET_TAPPED)
                );

                // Create intent for note list widget service
                Intent intent = new Intent(context, NoteListWidgetLightService.class);
                intent.putExtra(NoteListWidgetFactory.EXTRA_IS_LIGHT, true);
                intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
                views.setRemoteAdapter(R.id.widget_list, intent);

                // Create intent to navigate to note editor on note list item click
                Intent intentItem = new Intent(context, NoteEditorActivity.class);
                PendingIntent pendingIntentItem = null;
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    pendingIntentItem = PendingIntent.getActivity(context, appWidgetId, intentItem, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                } else {
                    // Pre-S PendingIntents are mutable by default, which this template requires so each
                    // row's fillInIntent can merge; FLAG_MUTABLE cannot be passed below API 31.
                    pendingIntentItem = PendingIntent.getActivity(context, appWidgetId, intentItem, PendingIntent.FLAG_UPDATE_CURRENT);
                }
                views.setPendingIntentTemplate(R.id.widget_list, pendingIntentItem);

                // Create intent to navigate to note editor on note list add button click
                views.setOnClickPendingIntent(
                    R.id.widget_button,
                    getNoteListWidgetButtonPendingIntent(context, appWidgetId, NOTE_LIST_WIDGET_BUTTON_TAPPED)
                );

                views.setEmptyView(R.id.widget_list, R.id.widget_text);
                views.setTextColor(R.id.widget_text, context.getResources().getColor(R.color.text_title_light, context.getTheme()));
                views.setTextViewText(R.id.widget_text, context.getResources().getString(R.string.empty_notes_widget));
                views.setViewVisibility(R.id.widget_text, View.GONE);
                views.setViewVisibility(R.id.widget_list, View.VISIBLE);
            } else {
                // Create intent to navigate to notes activity on widget click
                views.setOnClickPendingIntent(
                    R.id.widget_layout,
                    getNoteListWidgetLayoutPendingIntent(context, appWidgetId, NOTE_LIST_WIDGET_TAPPED)
                );

                // Create intent to navigate to note editor on note list add button click
                views.setOnClickPendingIntent(
                    R.id.widget_button,
                    getNoteListWidgetButtonPendingIntent(context, appWidgetId, NOTE_LIST_WIDGET_BUTTON_TAPPED)
                );

                views.setTextColor(R.id.widget_text, context.getResources().getColor(R.color.text_title_light, context.getTheme()));
                views.setTextViewText(R.id.widget_text, context.getResources().getString(R.string.empty_notes_widget));
                views.setViewVisibility(R.id.widget_text, View.VISIBLE);
                views.setViewVisibility(R.id.widget_list, View.GONE);
            }
        }

        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list);
        appWidgetManager.updateAppWidget(appWidgetId, views);
    }
}
