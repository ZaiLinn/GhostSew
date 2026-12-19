package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.utils.requests.CaptionTrackRequest;
import app.morphe.extension.youtube.patches.utils.requests.CaptionTrackRequest.Line;

/** Search the same caption track used for transcript copying. */
final class TranscriptSearchPatch {
    private TranscriptSearchPatch() {}

    static List<Line> matches(List<Line> lines, String query) {
        String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return lines;
        List<Line> hits = new ArrayList<>();
        for (Line line : lines) {
            if (line.text().toLowerCase(Locale.ROOT).contains(needle)) hits.add(line);
        }
        return hits;
    }

    static void open() {
        String video = VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(video)) return;
        Utils.showToastShort(str("morphe_transcript_search_loading"));
        Utils.runOnBackgroundThread(() -> {
            try {
                var track = CaptionTrackRequest.fetchCaptions(video).transcriptTrack(Requester.getAppLocale());
                List<Line> lines = track == null ? List.of() : CaptionTrackRequest.fetchLines(track.url());
                Utils.runOnMainThread(() -> {
                    Activity activity = Utils.getActivity();
                    if (activity == null || activity.isFinishing() || activity.isDestroyed()
                            || !video.equals(VideoInformation.getVideoId())) return;
                    if (lines.isEmpty()) Utils.showToastShort(str("morphe_transcript_search_no_transcript"));
                    else show(activity, video, lines);
                });
            } catch (Exception ex) {
                Utils.runOnMainThread(() -> Utils.showToastShort(str("morphe_transcript_search_error")));
            }
        });
    }

    private static void show(Activity activity, String video, List<Line> lines) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        EditText search = new EditText(activity);
        search.setSingleLine(true);
        search.setHint(str("morphe_transcript_search_hint"));
        layout.addView(search);
        ListView list = new ListView(activity);
        layout.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        TextView empty = new TextView(activity);
        empty.setText(str("morphe_transcript_search_no_matches"));
        layout.addView(empty);
        list.setEmptyView(empty);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(str("morphe_transcript_search_menu_title"))
                .setView(layout).setNegativeButton(android.R.string.cancel, null).create();
        class Results implements TextWatcher {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable text) {
                List<Line> hits = matches(lines, text.toString());
                list.setAdapter(new ArrayAdapter<Line>(activity, android.R.layout.simple_list_item_1, hits) {
                    @Override public android.view.View getView(int position, android.view.View reuse, ViewGroup parent) {
                        TextView row = (TextView) super.getView(position, reuse, parent);
                        Line hit = hits.get(position);
                        row.setText(DateUtils.formatElapsedTime(hit.startMs() / 1000) + "   " + hit.text());
                        return row;
                    }
                });
                list.setOnItemClickListener((parent, row, index, id) -> {
                    if (video.equals(VideoInformation.getVideoId())) VideoInformation.seekTo(hits.get(index).startMs());
                    dialog.dismiss();
                });
            }
        }
        Results results = new Results();
        search.addTextChangedListener(results);
        results.afterTextChanged(search.getText());
        dialog.show();
    }
}
