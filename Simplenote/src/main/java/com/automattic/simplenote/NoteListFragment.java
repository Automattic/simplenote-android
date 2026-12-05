package com.automattic.simplenote;

import static com.automattic.simplenote.analytics.AnalyticsTracker.CATEGORY_SEARCH;
import static com.automattic.simplenote.analytics.AnalyticsTracker.Stat.RECENT_SEARCH_TAPPED;
import static com.automattic.simplenote.models.Suggestion.Type.HISTORY;
import static com.automattic.simplenote.models.Suggestion.Type.QUERY;
import static com.automattic.simplenote.models.Suggestion.Type.TAG;
import static com.automattic.simplenote.search.SearchQueryBuilder.TAG_PREFIX;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.automattic.simplenote.analytics.AnalyticsTracker;
import com.automattic.simplenote.models.Note;
import com.automattic.simplenote.models.NoteListItem;
import com.automattic.simplenote.models.Suggestion;
import com.automattic.simplenote.utils.AppLog;
import com.automattic.simplenote.utils.AppLog.Type;
import com.automattic.simplenote.utils.BrowserUtils;
import com.automattic.simplenote.utils.DisplayUtils;
import com.automattic.simplenote.utils.DrawableUtils;
import com.automattic.simplenote.utils.NetworkUtils;
import com.automattic.simplenote.utils.PrefUtils;
import com.automattic.simplenote.utils.SimplenoteLinkify;
import com.automattic.simplenote.utils.WidgetUtils;
import com.automattic.simplenote.viewmodels.NoteListUpdate;
import com.automattic.simplenote.viewmodels.NoteListViewModel;
import com.automattic.simplenote.viewmodels.SuggestionsUpdate;
import com.automattic.simplenote.widgets.RobotoRegularTextView;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import com.simperium.client.Bucket;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import dagger.hilt.android.AndroidEntryPoint;

/**
 * A list fragment representing a list of Notes. This fragment also supports
 * tablet devices by allowing list items to be given an 'activated' state upon
 * selection. This helps indicate which item is currently being viewed in a
 * {@link NoteEditorFragment}.
 * <p>
 * Activities containing this fragment MUST implement the {@link Callbacks}
 * interface.
 */
@AndroidEntryPoint
public class NoteListFragment extends Fragment implements ActionMode.Callback, NoteListAdapter.Listener {
    private static final String STATE_ACTIVATED_NOTE_ID = "activated_note_id";
    public static final String ACTION_NEW_NOTE = "com.automattic.simplenote.NEW_NOTE";

    private static final Callbacks sCallbacks = new Callbacks() {
        @Override
        public void onActionModeCreated() {
        }

        @Override
        public void onActionModeDestroyed() {
        }

        @Override
        public void onNoteSelected(
            String noteID,
            String matchOffsets,
            boolean isMarkdownEnabled,
            boolean isPreviewEnabled
        ) {
        }
    };

    protected NoteListAdapter mNotesAdapter;
    private ActionMode mActionMode;
    private View mRootView;
    private LinearLayout mEmptyView;
    private RobotoRegularTextView mEmptyViewButton;
    private ImageView mEmptyViewImage;
    private TextView mEmptyViewText;
    private View mDividerLine;
    private FloatingActionButton mFloatingActionButton;
    private boolean mIsCondensedNoteList;
    private boolean mActivateOnItemClick;
    private boolean mLongClickable = true;
    private boolean mPendingSelectFirstNote;
    private RecyclerView mList;
    private RecyclerView mSuggestionList;
    private RelativeLayout mSuggestionLayout;
    private String mActivatedNoteId;
    private String mSelectedNoteId;
    private SuggestionAdapter mSuggestionAdapter;
    private NoteListViewModel mViewModel;
    private List<NoteListItem> mCurrentItems = Collections.emptyList();
    private final LinkedHashSet<String> mSelectedNoteKeys = new LinkedHashSet<>();

    /**
     * The search string the delivered snapshot was built against, never the live query text.
     */
    private String mRenderedSearchSnapshot;
    private int mTitleFontSize;
    private int mPreviewFontSize;
    private int mSortOrder;
    private Callbacks mCallbacks = sCallbacks;

    public NoteListFragment() {
    }

    @Override
    public void onNoteClick(@NonNull NoteListItem item, int position) {
        if (!isAdded()) {
            return;
        }

        if (mActionMode != null) {
            toggleNoteSelection(item.getSimperiumKey());
            return;
        }

        if (mActivateOnItemClick) {
            mActivatedNoteId = item.getSimperiumKey();
            submitAdapterRows();
        }

        mCallbacks.onNoteSelected(
            item.getSimperiumKey(),
            item.getMatchOffsets(),
            item.isMarkdownEnabled(),
            item.isPreviewEnabled()
        );
    }

    @Override
    public boolean onNoteLongClick(@NonNull NoteListItem item, int position) {
        if (!isAdded() || !mLongClickable) {
            return false;
        }

        if (mActionMode == null) {
            mSelectedNoteKeys.clear();
            mSelectedNoteKeys.add(item.getSimperiumKey());
            mActionMode = requireActivity().startActionMode(this);
            if (mActionMode == null) {
                mSelectedNoteKeys.clear();
                return false;
            }
            updateActionModeTitle();
            submitAdapterRows();
            return true;
        }

        toggleNoteSelection(item.getSimperiumKey());
        return true;
    }

    @Override
    public void onNoteSecondaryClick(@NonNull View view, @NonNull NoteListItem item, int position) {
        showPopupMenuAtPosition(view, item);
    }

    private void toggleNoteSelection(String simperiumKey) {
        if (!mSelectedNoteKeys.remove(simperiumKey)) {
            mSelectedNoteKeys.add(simperiumKey);
        }

        if (mSelectedNoteKeys.isEmpty()) {
            if (mActionMode != null) {
                mActionMode.finish();
            }
            return;
        }

        updateActionModeTitle();
        submitAdapterRows();
    }

    private void updateActionModeTitle() {
        if (mActionMode == null || !isAdded()) {
            return;
        }

        int checkedCount = mSelectedNoteKeys.size();
        if (checkedCount == 0) {
            mActionMode.setTitle("");
        } else {
            mActionMode.setTitle(
                getResources().getQuantityString(R.plurals.selected_notes, checkedCount, checkedCount)
            );
        }

        mActionMode.invalidate();
    }

    @Override
    public boolean onCreateActionMode(ActionMode actionMode, Menu menu) {
        mCallbacks.onActionModeCreated();
        MenuInflater inflater = actionMode.getMenuInflater();
        inflater.inflate(R.menu.bulk_edit, menu);
        DrawableUtils.tintMenuWithAttribute(getActivity(), menu, R.attr.colorPrimary);
        mActionMode = actionMode;
        updateActionModeTitle();
        return true;
    }

    @Override
    public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
        return false;
    }

    @Override
    public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
        if (!mSelectedNoteKeys.isEmpty()) {
            int itemId = item.getItemId();
            if (itemId == R.id.menu_link) {
                AnalyticsTracker.track(
                    AnalyticsTracker.Stat.INTERNOTE_LINK_COPIED,
                    AnalyticsTracker.CATEGORY_LINK,
                    "internote_link_copied_list"
                );
                BrowserUtils.copyToClipboard(requireContext(), getSelectedNoteLinks());
                mode.finish();
                return true;
            } else if (itemId == R.id.menu_trash) {
                trashSelectedNotes();
                return true;
            } else if (itemId == R.id.menu_pin) {
                pinSelectedNotes();
                return true;
            }
        }

        return false;
    }

    private void pinSelectedNotes() {
        List<String> notesToPin = new ArrayList<>();
        List<String> notesToUnpin = new ArrayList<>();

        for (NoteListItem note : mCurrentItems) {
            if (mSelectedNoteKeys.contains(note.getSimperiumKey())) {
                if (note.isPinned()) {
                    notesToUnpin.add(note.getSimperiumKey());
                } else {
                    notesToPin.add(note.getSimperiumKey());
                }
            }
        }

        mViewModel.pinNotes(notesToPin, notesToUnpin, () -> {
            if (mActionMode != null) {
                mActionMode.finish();
            }
            refreshList();
        });
    }

    private void trashSelectedNotes() {
        List<String> notesToTrash = new ArrayList<>();
        List<String> notesToRestore = new ArrayList<>();
        final List<String> deletedNoteIds = new ArrayList<>();

        for (NoteListItem note : mCurrentItems) {
            if (mSelectedNoteKeys.contains(note.getSimperiumKey())) {
                deletedNoteIds.add(note.getSimperiumKey());
                if (note.isDeleted()) {
                    notesToRestore.add(note.getSimperiumKey());
                } else {
                    notesToTrash.add(note.getSimperiumKey());
                }
            }
        }

        mViewModel.trashNotes(notesToTrash, notesToRestore, () -> {
            Activity activity = getActivity();
            if (activity instanceof NotesActivity) {
                ((NotesActivity) activity).showUndoBarWithNoteIds(deletedNoteIds);
            }

            if (!isDetached() && isAdded()) {
                updateSelectionAfterTrashAction(deletedNoteIds);
                if (mActionMode != null) {
                    mActionMode.finish();
                }
                refreshList();
            }
        });
    }

    private String getSelectedNoteLinks() {
        StringBuilder links = new StringBuilder();

        for (NoteListItem note : mCurrentItems) {
            if (mSelectedNoteKeys.contains(note.getSimperiumKey())) {
                links.append(SimplenoteLinkify.getNoteLinkWithTitle(note.getTitle(), note.getSimperiumKey()))
                    .append("\n");
            }
        }

        return links.toString();
    }

    public List<Integer> getSelectedNotesPositions() {
        if (!mSelectedNoteKeys.isEmpty()) {
            return positionsForKeys(mSelectedNoteKeys);
        }
        if (mActivatedNoteId != null) {
            return positionsForKeys(Collections.singletonList(mActivatedNoteId));
        }
        return Collections.emptyList();
    }

    public Set<String> getSelectedNoteKeys() {
        return Collections.unmodifiableSet(mSelectedNoteKeys);
    }

    public boolean isInActionMode() {
        return mActionMode != null;
    }

    private List<Integer> positionsForKeys(Collection<String> keys) {
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < mCurrentItems.size(); i++) {
            if (keys.contains(mCurrentItems.get(i).getSimperiumKey())) {
                positions.add(i);
            }
        }
        return positions;
    }

    public void updateSelectionAfterTrashAction() {
        updateSelectionAfterTrashAction(
            !mSelectedNoteKeys.isEmpty()
                ? mSelectedNoteKeys
                : (mActivatedNoteId != null ? Collections.singletonList(mActivatedNoteId) : Collections.emptyList())
        );
    }

    public void updateSelectionAfterTrashAction(Collection<String> trashedNoteIds) {
        if (!DisplayUtils.isLargeScreenLandscape(getActivity())) {
            return;
        }

        List<Integer> deletedNotesPositions = positionsForKeys(trashedNoteIds);
        if (deletedNotesPositions.isEmpty() && mActivatedNoteId != null) {
            deletedNotesPositions = positionsForKeys(Collections.singletonList(mActivatedNoteId));
        }
        if (deletedNotesPositions.isEmpty()) {
            return;
        }

        int firstDeletedNote = deletedNotesPositions.get(0);
        int positionToSelect = -1;
        for (int i = firstDeletedNote + 1; i < mCurrentItems.size(); i++) {
            if (!deletedNotesPositions.contains(i)) {
                positionToSelect = i;
                break;
            }
        }
        if (positionToSelect == -1) {
            for (int i = firstDeletedNote - 1; i >= 0; i--) {
                if (!deletedNotesPositions.contains(i)) {
                    positionToSelect = i;
                    break;
                }
            }
        }

        if (positionToSelect != -1) {
            NoteListItem noteToSelect = mCurrentItems.get(positionToSelect);
            mCallbacks.onNoteSelected(
                noteToSelect.getSimperiumKey(),
                null,
                noteToSelect.isMarkdownEnabled(),
                noteToSelect.isPreviewEnabled()
            );
            mSelectedNoteId = noteToSelect.getSimperiumKey();
        } else {
            mActivatedNoteId = null;
            mSelectedNoteId = null;
            Activity activity = getActivity();
            if (activity instanceof NotesActivity) {
                ((NotesActivity) activity).showDetailPlaceholder();
            }
        }
    }

    @Override
    public void onDestroyActionMode(ActionMode mode) {
        mCallbacks.onActionModeDestroyed();
        mActionMode = null;
        mSelectedNoteKeys.clear();
        Activity activity = getActivity();
        if (activity != null) {
            setActivateOnItemClick(DisplayUtils.isLargeScreenLandscape(activity));
            if (mSelectedNoteId == null && activity instanceof NotesActivity) {
                ((NotesActivity) activity).showDetailPlaceholder();
            }
        } else {
            submitAdapterRows();
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppLog.add(Type.NETWORK, NetworkUtils.getNetworkInfo(requireContext()));
        AppLog.add(Type.SCREEN, "Created (NoteListFragment)");
        mViewModel = new ViewModelProvider(this).get(NoteListViewModel.class);

        if (savedInstanceState != null) {
            mViewModel.stopSearching();
            mViewModel.clearSearchQuery();
        }
    }

    protected void getPrefs() {
        mIsCondensedNoteList = PrefUtils.getBoolPref(getActivity(), PrefUtils.PREF_CONDENSED_LIST, false);
        mTitleFontSize = PrefUtils.getFontSize(getActivity());
        mPreviewFontSize = mTitleFontSize - 2;
        mSortOrder = PrefUtils.getIntPref(getActivity(), PrefUtils.PREF_SORT_ORDER);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_notes_list, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        Activity activity = requireActivity();
        if (activity instanceof NotesActivity) {
            NotesActivity notesActivity = (NotesActivity) activity;
            if (ACTION_NEW_NOTE.equals(notesActivity.getIntent().getAction()) &&
                !notesActivity.userIsUnauthorized()) {
                createNewNote("", "new_note_shortcut");
            }
        }

        if (savedInstanceState != null) {
            mActivatedNoteId = savedInstanceState.getString(STATE_ACTIVATED_NOTE_ID);
        }

        getPrefs();

        mRootView = view.findViewById(R.id.list_root);

        mEmptyView = view.findViewById(android.R.id.empty);
        mEmptyView.setVisibility(View.GONE);
        mEmptyViewButton = mEmptyView.findViewById(R.id.button);
        mEmptyViewImage = mEmptyView.findViewById(R.id.image);
        mEmptyViewText = mEmptyView.findViewById(R.id.text);
        setEmptyListImage(R.drawable.ic_notes_24dp);
        setEmptyListMessage(getString(R.string.empty_notes_all));
        mDividerLine = view.findViewById(R.id.divider_line);

        mFloatingActionButton = view.findViewById(R.id.fab_button);
        mFloatingActionButton.setOnClickListener(v -> createNewNote("", "action_bar_button"));
        mFloatingActionButton.setOnLongClickListener(v -> {
            if (v.isHapticFeedbackEnabled()) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            Toast.makeText(getContext(), requireContext().getString(R.string.new_note), Toast.LENGTH_SHORT).show();
            return true;
        });

        mSuggestionLayout = view.findViewById(R.id.suggestion_layout);
        mSuggestionList = view.findViewById(R.id.suggestion_list);
        mSuggestionAdapter = new SuggestionAdapter(new ArrayList<>());
        mSuggestionList.setAdapter(mSuggestionAdapter);
        mSuggestionList.setLayoutManager(new LinearLayoutManager(requireContext()));

        mList = view.findViewById(android.R.id.list);
        mList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mNotesAdapter = new NoteListAdapter(activity, this);
        mList.setAdapter(mNotesAdapter);

        if (DisplayUtils.isLargeScreenLandscape(activity)) {
            setActivateOnItemClick(true);
            mDividerLine.setVisibility(View.VISIBLE);
        }

        mViewModel.getNoteList().observe(getViewLifecycleOwner(), this::onNoteListUpdated);
        mViewModel.getSuggestions().observe(getViewLifecycleOwner(), this::onSuggestionsUpdated);
    }

    @Override
    public void onDestroyView() {
        if (mActionMode != null) {
            mActionMode.finish();
        }
        super.onDestroyView();
    }

    private void onSuggestionsUpdated(SuggestionsUpdate update) {
        if (update.isRecentSearches()) {
            mSuggestionAdapter.updateItems(update.getSuggestions());
        } else {
            mSuggestionAdapter = new SuggestionAdapter(update.getSuggestions());
            mSuggestionList.setAdapter(mSuggestionAdapter);
        }
    }

    private void onNoteListUpdated(NoteListUpdate update) {
        Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }

        mRenderedSearchSnapshot = update.getSearchSnapshot();
        mCurrentItems = update.getItems();
        pruneSelectionToCurrentItems();
        updateEmptyView(mCurrentItems.isEmpty());

        boolean runSideEffects = update.consumeSideEffects();
        if (runSideEffects) {
            if (update.isFromNavSelect() && DisplayUtils.isLargeScreenLandscape(activity)) {
                if (mCurrentItems.isEmpty()) {
                    mPendingSelectFirstNote = false;
                    if (activity instanceof NotesActivity) {
                        ((NotesActivity) activity).showDetailPlaceholder();
                    }
                } else {
                    mPendingSelectFirstNote = true;
                }
            }

            if (activity instanceof NotesActivity) {
                ((NotesActivity) activity).updateTrashMenuItem(true);
            }
        }

        submitAdapterRows();
    }

    private void pruneSelectionToCurrentItems() {
        if (mSelectedNoteKeys.isEmpty()) {
            return;
        }

        Set<String> validKeys = new HashSet<>(mCurrentItems.size());
        for (NoteListItem item : mCurrentItems) {
            validKeys.add(item.getSimperiumKey());
        }
        mSelectedNoteKeys.retainAll(validKeys);

        if (mActionMode != null) {
            if (mSelectedNoteKeys.isEmpty()) {
                mActionMode.finish();
            } else {
                updateActionModeTitle();
            }
        }
    }

    private void updateEmptyView(boolean isEmpty) {
        if (mEmptyView != null) {
            mEmptyView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        }
        if (mList != null) {
            mList.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        }
    }

    private boolean isRowActivated(String simperiumKey) {
        if (mActionMode != null) {
            return mSelectedNoteKeys.contains(simperiumKey);
        }
        return mActivateOnItemClick && simperiumKey.equals(mActivatedNoteId);
    }

    private void submitAdapterRows() {
        if (mNotesAdapter == null) {
            return;
        }

        NoteListDisplayConfig config = new NoteListDisplayConfig(
            mViewModel != null && mViewModel.isSearching(),
            mRenderedSearchSnapshot,
            mIsCondensedNoteList,
            mTitleFontSize,
            mPreviewFontSize,
            mSortOrder
        );

        List<NoteListRow> rows = new ArrayList<>(mCurrentItems.size());
        for (NoteListItem item : mCurrentItems) {
            rows.add(new NoteListRow(item, config, isRowActivated(item.getSimperiumKey())));
        }

        mNotesAdapter.submitList(rows, this::onRowsCommitted);
    }

    private void onRowsCommitted() {
        Activity activity = getActivity();
        if (!isAdded() || activity == null || activity.isFinishing()) {
            return;
        }

        if (mPendingSelectFirstNote) {
            mPendingSelectFirstNote = false;
            selectFirstNote();
        }

        if (mSelectedNoteId != null) {
            String pendingNoteId = mSelectedNoteId;
            mSelectedNoteId = null;
            setNoteSelected(pendingNoteId);
        }
    }

    public void showListPadding(boolean show) {
        if (mList == null) {
            return;
        }
        mList.setPadding(
            mList.getPaddingLeft(),
            mList.getPaddingTop(),
            mList.getPaddingRight(),
            show ? (int) getResources().getDimension(R.dimen.note_list_item_padding_bottom_button) : 0
        );
    }

    public void createNewNote(String title, String label) {
        if (!isAdded()) {
            return;
        }

        addNote(title);
        AnalyticsTracker.track(
            AnalyticsTracker.Stat.LIST_NOTE_CREATED,
            AnalyticsTracker.CATEGORY_NOTE,
            label
        );
    }

    @Override
    public void onAttach(@NonNull Context activity) {
        super.onAttach(activity);

        if (!(activity instanceof Callbacks)) {
            throw new IllegalStateException("Activity must implement fragment's callbacks.");
        }

        mCallbacks = (Callbacks) activity;
    }

    @Override
    public void onResume() {
        super.onResume();
        getPrefs();

        if (mViewModel.isSearching()) {
            mViewModel.refreshListForSearch();
        } else {
            refreshList();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        AppLog.add(Type.SCREEN, "Paused (NoteListFragment)");
    }

    @Override
    public void onDetach() {
        super.onDetach();
        mCallbacks = sCallbacks;
    }

    public void setEmptyListButton(String message) {
        if (mEmptyViewButton != null) {
            if (!message.isEmpty()) {
                mEmptyViewButton.setVisibility(View.VISIBLE);
                mEmptyViewButton.setText(message);
            } else {
                mEmptyViewButton.setVisibility(View.GONE);
            }
        }
    }

    public void setEmptyListImage(@DrawableRes int image) {
        if (mEmptyViewImage != null) {
            if (image != -1) {
                mEmptyViewImage.setVisibility(View.VISIBLE);
                mEmptyViewImage.setImageResource(image);
            } else {
                mEmptyViewImage.setVisibility(View.GONE);
            }
        }
    }

    public void setEmptyListMessage(String message) {
        if (mEmptyViewText != null && message != null) {
            mEmptyViewText.setText(message);
        }
    }

    public void selectFirstNote() {
        if (!mCurrentItems.isEmpty()) {
            NoteListItem selectedNote = mCurrentItems.get(0);
            mCallbacks.onNoteSelected(
                selectedNote.getSimperiumKey(),
                null,
                selectedNote.isMarkdownEnabled(),
                selectedNote.isPreviewEnabled()
            );
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mActivatedNoteId != null) {
            outState.putString(STATE_ACTIVATED_NOTE_ID, mActivatedNoteId);
        }
    }

    public View getRootView() {
        return mRootView;
    }

    public void setLongClickable(boolean longClickable) {
        mLongClickable = longClickable;
        if (!longClickable && mActionMode != null) {
            mActionMode.finish();
        }
    }

    public boolean isLongClickable() {
        return mLongClickable;
    }

    public void setActivateOnItemClick(boolean activateOnItemClick) {
        mActivateOnItemClick = activateOnItemClick;
        if (!activateOnItemClick) {
            mActivatedNoteId = null;
        }
        submitAdapterRows();
    }

    public void setActivatedPosition(int position) {
        if (position < 0 || position >= mCurrentItems.size()) {
            mActivatedNoteId = null;
        } else {
            mActivatedNoteId = mCurrentItems.get(position).getSimperiumKey();
        }
        submitAdapterRows();
    }

    public void clearActivatedNote() {
        mActivatedNoteId = null;
        mSelectedNoteId = null;
        submitAdapterRows();
    }

    public void scrollToNote(String noteId) {
        if (mList == null || noteId == null) {
            return;
        }

        for (int i = 0; i < mCurrentItems.size(); i++) {
            if (noteId.equals(mCurrentItems.get(i).getSimperiumKey())) {
                mList.smoothScrollToPosition(i);
                break;
            }
        }
    }

    public void setDividerVisible(boolean visible) {
        if (mDividerLine != null) {
            mDividerLine.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    public void setFloatingActionButtonVisible(boolean visible) {
        if (mFloatingActionButton == null) {
            return;
        }

        if (visible) {
            mFloatingActionButton.show();
        } else {
            mFloatingActionButton.hide();
        }
    }

    public void refreshList() {
        refreshList(false);
    }

    public void refreshList(boolean fromNav) {
        // Detached-refresh contract, pinned by NoteListFragmentLifecycleTest: schedule nothing,
        // throw nothing. The guard must run before any view model access because a never-attached
        // fragment has no view model at all.
        Context context = getContext();
        if (context == null) {
            return;
        }

        Activity activity = getActivity();
        if (!(activity instanceof NotesActivity)) {
            return;
        }

        NotesActivity notesActivity = (NotesActivity) activity;
        mViewModel.refreshList(notesActivity.getSelectedTag().getFilter(), fromNav);

        WidgetUtils.updateNoteWidgets(context.getApplicationContext());
    }

    public void refreshListFromNavSelect() {
        refreshList(true);
    }

    public void addNote(String title) {
        NotesActivity notesActivity = (NotesActivity) requireActivity();

        if (!DisplayUtils.isLargeScreenLandscape(notesActivity)) {
            notesActivity.muteNoteChanges();
        }

        Simplenote simplenote = (Simplenote) requireActivity().getApplication();
        Bucket<Note> notesBucket = simplenote.getNotesBucket();
        final Note note = notesBucket.newObject();
        note.setContent(title);
        note.setCreationDate(Calendar.getInstance());
        note.setModificationDate(note.getCreationDate());
        note.setMarkdownEnabled(PrefUtils.getBoolPref(getActivity(), PrefUtils.PREF_MARKDOWN_ENABLED, false));

        if (notesActivity.getSelectedTag() != null && notesActivity.getSelectedTag().name != null) {
            String tagName = notesActivity.getSelectedTag().name;

            if (!tagName.equals(getString(R.string.all_notes)) &&
                !tagName.equals(getString(R.string.trash)) &&
                !tagName.equals(getString(R.string.untagged_notes))) {
                note.setTagString(tagName);
            }
        }

        note.save();

        if (DisplayUtils.isLargeScreenLandscape(getActivity())) {
            new Handler().postDelayed(
                () -> mCallbacks.onNoteSelected(
                    note.getSimperiumKey(),
                    null,
                    note.isMarkdownEnabled(),
                    note.isPreviewEnabled()
                ),
                50
            );
        } else {
            Bundle arguments = new Bundle();
            arguments.putString(NoteEditorFragment.ARG_ITEM_ID, note.getSimperiumKey());
            arguments.putBoolean(NoteEditorFragment.ARG_NEW_NOTE, true);
            arguments.putBoolean(NoteEditorFragment.ARG_MARKDOWN_ENABLED, note.isMarkdownEnabled());
            arguments.putBoolean(NoteEditorFragment.ARG_PREVIEW_ENABLED, note.isPreviewEnabled());
            Intent editNoteIntent = new Intent(getActivity(), NoteEditorActivity.class);
            editNoteIntent.putExtras(arguments);

            requireActivity().startActivityForResult(editNoteIntent, Simplenote.INTENT_EDIT_NOTE);
        }
    }

    public void setNoteSelected(String selectedNoteID) {
        if (selectedNoteID != null) {
            for (int i = 0; i < mCurrentItems.size(); i++) {
                if (selectedNoteID.equals(mCurrentItems.get(i).getSimperiumKey())) {
                    mActivatedNoteId = selectedNoteID;
                    mSelectedNoteId = null;
                    submitAdapterRows();
                    return;
                }
            }
        }

        // Didn't find the note yet; try again once the next list update commits.
        mSelectedNoteId = selectedNoteID;
    }

    public void searchNotes(String searchString, boolean isSubmit) {
        mSuggestionLayout.setVisibility(isSubmit ? View.GONE : View.VISIBLE);
        mViewModel.searchNotes(searchString, isSubmit);
    }

    public void clearSearch() {
        mViewModel.stopSearching();
        mSuggestionLayout.setVisibility(View.GONE);
        refreshList();

        if (mViewModel.hasSearchQuery()) {
            mViewModel.clearSearchQuery();
            refreshList();
        }
    }

    public void addSearchItem(String item, int index) {
        mViewModel.addRecentSearch(item, index);
    }

    public interface Callbacks {
        void onActionModeCreated();

        void onActionModeDestroyed();

        void onNoteSelected(
            String noteID,
            String matchOffsets,
            boolean isMarkdownEnabled,
            boolean isPreviewEnabled
        );
    }

    private class SuggestionAdapter extends RecyclerView.Adapter<SuggestionAdapter.ViewHolder> {
        private final List<Suggestion> mSuggestions;

        private SuggestionAdapter(List<Suggestion> suggestions) {
            mSuggestions = new ArrayList<>(suggestions);
        }

        @Override
        public int getItemCount() {
            return mSuggestions.size();
        }

        @Override
        public int getItemViewType(int position) {
            return mSuggestions.get(position).getType();
        }

        @SuppressLint("SetTextI18n")
        @Override
        public void onBindViewHolder(@NonNull final ViewHolder holder, final int position) {
            switch (holder.mViewType) {
                case HISTORY:
                    holder.mSuggestionText.setText(mSuggestions.get(position).getName());
                    holder.mSuggestionIcon.setImageResource(R.drawable.ic_history_24dp);
                    holder.mButtonDelete.setVisibility(View.VISIBLE);
                    break;
                case QUERY:
                    holder.mSuggestionText.setText(mSuggestions.get(position).getName());
                    holder.mSuggestionIcon.setImageResource(R.drawable.ic_search_24dp);
                    holder.mButtonDelete.setVisibility(View.GONE);
                    break;
                case TAG:
                    holder.mSuggestionText.setText(TAG_PREFIX + mSuggestions.get(position).getName());
                    holder.mSuggestionIcon.setImageResource(R.drawable.ic_tag_24dp);
                    holder.mButtonDelete.setVisibility(View.GONE);
                    break;
            }

            holder.mButtonDelete.setOnClickListener(view -> {
                if (!isAdded()) {
                    return;
                }

                final String item = holder.mSuggestionText.getText().toString();
                mViewModel.removeRecentSearch(item);
                Snackbar
                    .make(getRootView(), R.string.snackbar_deleted_recent_search, Snackbar.LENGTH_LONG)
                    .setAction(getString(R.string.undo), v -> mViewModel.restoreRemovedRecentSearch(item))
                    .show();
            });
            holder.mButtonDelete.setOnLongClickListener(v -> {
                if (v.isHapticFeedbackEnabled()) {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }

                Toast.makeText(
                    getContext(),
                    requireContext().getString(R.string.description_delete_item),
                    Toast.LENGTH_SHORT
                ).show();
                return true;
            });

            holder.mView.setOnClickListener(view -> {
                Activity activity = getActivity();
                if (activity instanceof NotesActivity) {
                    ((NotesActivity) activity).submitSearch(holder.mSuggestionText.getText().toString());
                }

                if (holder.mViewType == HISTORY) {
                    AnalyticsTracker.track(
                        RECENT_SEARCH_TAPPED,
                        CATEGORY_SEARCH,
                        "recent_search_tapped"
                    );
                }
            });
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View itemView = LayoutInflater.from(requireContext())
                .inflate(R.layout.search_suggestion, parent, false);
            return new ViewHolder(itemView, viewType);
        }

        private class ViewHolder extends RecyclerView.ViewHolder {
            private final ImageButton mButtonDelete;
            private final ImageView mSuggestionIcon;
            private final TextView mSuggestionText;
            private final View mView;
            private final int mViewType;

            private ViewHolder(View itemView, int viewType) {
                super(itemView);
                mView = itemView;
                mViewType = viewType;
                mSuggestionText = itemView.findViewById(R.id.suggestion_text);
                mSuggestionIcon = itemView.findViewById(R.id.suggestion_icon);
                mButtonDelete = itemView.findViewById(R.id.suggestion_delete);
            }
        }

        private void updateItems(List<Suggestion> suggestions) {
            DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(
                new SuggestionDiffCallback(mSuggestions, suggestions)
            );
            mSuggestions.clear();
            mSuggestions.addAll(suggestions);
            diffResult.dispatchUpdatesTo(this);
        }
    }

    private static class SuggestionDiffCallback extends DiffUtil.Callback {
        private final List<Suggestion> mListNew;
        private final List<Suggestion> mListOld;

        private SuggestionDiffCallback(List<Suggestion> oldList, List<Suggestion> newList) {
            mListOld = oldList;
            mListNew = newList;
        }

        @Override
        public boolean areContentsTheSame(int itemPositionOld, int itemPositionNew) {
            Suggestion itemOld = mListOld.get(itemPositionOld);
            Suggestion itemNew = mListNew.get(itemPositionNew);
            return itemOld.getName().equalsIgnoreCase(itemNew.getName());
        }

        @Override
        public boolean areItemsTheSame(int itemPositionOld, int itemPositionNew) {
            Suggestion itemOld = mListOld.get(itemPositionOld);
            Suggestion itemNew = mListNew.get(itemPositionNew);
            return itemOld.getName().equalsIgnoreCase(itemNew.getName());
        }

        @Override
        public int getNewListSize() {
            return mListNew.size();
        }

        @Override
        public int getOldListSize() {
            return mListOld.size();
        }
    }

    private void showPopupMenuAtPosition(View view, NoteListItem noteItem) {
        if (view.getContext() == null) {
            return;
        }

        PopupMenu popup = new PopupMenu(view.getContext(), view, Gravity.END);
        MenuInflater inflater = popup.getMenuInflater();
        inflater.inflate(R.menu.bulk_edit, popup.getMenu());

        if (!mLongClickable) {
            popup.getMenu().removeItem(R.id.menu_pin);
            MenuItem trashItem = popup.getMenu().findItem(R.id.menu_trash);
            if (trashItem != null) {
                trashItem.setTitle(R.string.restore);
            }
        } else {
            MenuItem pinItem = popup.getMenu().findItem(R.id.menu_pin);
            if (pinItem != null) {
                pinItem.setTitle(noteItem.isPinned() ? R.string.unpin_from_top : R.string.pin_to_top);
            }
        }

        popup.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.menu_link) {
                AnalyticsTracker.track(
                    AnalyticsTracker.Stat.INTERNOTE_LINK_COPIED,
                    AnalyticsTracker.CATEGORY_LINK,
                    "internote_link_copied_list"
                );
                BrowserUtils.copyToClipboard(
                    view.getContext(),
                    SimplenoteLinkify.getNoteLinkWithTitle(noteItem.getTitle(), noteItem.getSimperiumKey())
                );
                return true;
            } else if (itemId == R.id.menu_pin) {
                List<String> notesToPin = noteItem.isPinned()
                    ? Collections.emptyList()
                    : Collections.singletonList(noteItem.getSimperiumKey());
                List<String> notesToUnpin = noteItem.isPinned()
                    ? Collections.singletonList(noteItem.getSimperiumKey())
                    : Collections.emptyList();
                mViewModel.pinNotes(notesToPin, notesToUnpin, this::refreshList);
                return true;
            } else if (itemId == R.id.menu_trash) {
                Activity activity = getActivity();
                if (activity instanceof NotesActivity) {
                    ((NotesActivity) activity).trashNote(noteItem.getSimperiumKey(), !noteItem.isDeleted());
                }
                return true;
            }
            return false;
        });

        popup.show();
    }
}
