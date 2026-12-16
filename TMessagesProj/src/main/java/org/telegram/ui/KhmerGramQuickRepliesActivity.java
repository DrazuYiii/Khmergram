package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONException;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

/**
 * Editor screen for KHGram quick-reply templates:
 * add, edit, delete, reorder, export/import JSON, and reset to defaults.
 */
public class KhmerGramQuickRepliesActivity extends UniversalFragment {

    private static final int ID_ADD = 1;
    private static final int ID_EXPORT = 2;
    private static final int ID_IMPORT = 3;
    private static final int ID_RESET = 4;
    private static final int ID_PAIRING_SEND = 5;
    private static final int ID_PAIRING_RECEIVE = 6;
    private static final int ID_TEMPLATE_BASE = 1000;

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.KhmerGramQuickReplies);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        Context context = getContext();
        if (context == null) {
            return;
        }
        ArrayList<KhmerGramQuickReplies.Template> templates = KhmerGramQuickReplies.getTemplates(context);

        items.add(UItem.asButton(ID_ADD, R.drawable.msg_add, getString(R.string.KhmerGramQuickReplyAdd)).accent());
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(getString(R.string.KhmerGramQuickReplyListHeader)));
        for (int i = 0; i < templates.size(); i++) {
            KhmerGramQuickReplies.Template t = templates.get(i);
            String label = t.displayLabel();
            String preview = t.text.replace('\n', ' ').trim();
            if (!t.title.isEmpty() && !preview.isEmpty()) {
                label = t.title + " — " + (preview.length() > 42 ? preview.substring(0, 39) + "..." : preview);
            }
            UItem item = UItem.asButton(ID_TEMPLATE_BASE + i, R.drawable.msg_reply_small, label);
            item.intValue = i;
            items.add(item);
        }
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(getString(R.string.KhmerGramQuickReplyToolsHeader)));
        items.add(UItem.asButton(ID_EXPORT, R.drawable.msg_share, getString(R.string.KhmerGramQuickReplyExport)));
        items.add(UItem.asButton(ID_IMPORT, R.drawable.msg_download, getString(R.string.KhmerGramQuickReplyImport)));
        items.add(UItem.asButton(ID_PAIRING_SEND, R.drawable.msg_share, getString(R.string.KhmerGramPairingSend)));
        items.add(UItem.asButton(ID_PAIRING_RECEIVE, R.drawable.msg_download, getString(R.string.KhmerGramPairingReceive)));
        items.add(UItem.asButton(ID_RESET, R.drawable.msg_delete, getString(R.string.KhmerGramQuickReplyReset)).red());
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null || getParentActivity() == null) {
            return;
        }
        if (item.id == ID_ADD) {
            showEditDialog(-1);
        } else if (item.id == ID_EXPORT) {
            exportTemplates();
        } else if (item.id == ID_IMPORT) {
            showImportDialog();
        } else if (item.id == ID_PAIRING_SEND) {
            startPairingSend();
        } else if (item.id == ID_PAIRING_RECEIVE) {
            showPairingReceiveDialog();
        } else if (item.id == ID_RESET) {
            confirmReset();
        } else if (item.id >= ID_TEMPLATE_BASE) {
            showEditDialog(item.intValue);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item == null || item.id < ID_TEMPLATE_BASE || getParentActivity() == null) {
            return false;
        }
        final int index = item.intValue;
        ArrayList<KhmerGramQuickReplies.Template> templates = KhmerGramQuickReplies.getTemplates(getContext());
        if (index < 0 || index >= templates.size()) {
            return false;
        }
        CharSequence[] actions = new CharSequence[]{
            getString(R.string.KhmerGramQuickReplyEdit),
            getString(R.string.KhmerGramQuickReplyMoveUp),
            getString(R.string.KhmerGramQuickReplyMoveDown),
            getString(R.string.Copy),
            getString(R.string.Delete)
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(templates.get(index).displayLabel());
        builder.setItems(actions, (dialog, which) -> {
            if (which == 0) {
                showEditDialog(index);
            } else if (which == 1) {
                KhmerGramQuickReplies.moveTemplate(getContext(), index, index - 1);
                refreshList();
            } else if (which == 2) {
                KhmerGramQuickReplies.moveTemplate(getContext(), index, index + 1);
                refreshList();
            } else if (which == 3) {
                AndroidUtilities.addToClipboard(templates.get(index).text);
                BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
            } else if (which == 4) {
                KhmerGramQuickReplies.deleteTemplate(getContext(), index);
                refreshList();
                BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_delete, getString(R.string.KhmerGramQuickReplyDeleted)).show();
            }
        });
        showDialog(builder.create());
        return true;
    }

    private void refreshList() {
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void showEditDialog(final int index) {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        final boolean isNew = index < 0;
        ArrayList<KhmerGramQuickReplies.Template> templates = KhmerGramQuickReplies.getTemplates(context);
        KhmerGramQuickReplies.Template existing = (!isNew && index < templates.size()) ? templates.get(index) : null;

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(8));

        final EditText titleField = new EditText(context);
        titleField.setHint(getString(R.string.KhmerGramQuickReplyTitleHint));
        titleField.setSingleLine(true);
        titleField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        titleField.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        titleField.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
        if (existing != null) {
            titleField.setText(existing.title);
        }
        container.addView(titleField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        final EditText textField = new EditText(context);
        textField.setHint(getString(R.string.KhmerGramQuickReplyTextHint));
        textField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        textField.setMinLines(3);
        textField.setMaxLines(7);
        textField.setGravity(Gravity.TOP | Gravity.START);
        textField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        textField.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        textField.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
        if (existing != null) {
            textField.setText(existing.text);
        }
        container.addView(textField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider());
        builder.setTitle(getString(isNew ? R.string.KhmerGramQuickReplyAdd : R.string.KhmerGramQuickReplyEdit));
        builder.setView(container);
        builder.setPositiveButton(getString(R.string.Save), (dialog, which) -> {
            String title = titleField.getText() == null ? "" : titleField.getText().toString().trim();
            String text = textField.getText() == null ? "" : textField.getText().toString().trim();
            if (text.isEmpty()) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.KhmerGramQuickReplyEmptyError)).show();
                return;
            }
            if (isNew) {
                KhmerGramQuickReplies.addTemplate(context, title, text);
            } else {
                KhmerGramQuickReplies.updateTemplate(context, index, title, text);
            }
            refreshList();
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.KhmerGramQuickReplySaved)).show();
        });
        if (!isNew) {
            builder.setNeutralButton(getString(R.string.Delete), (dialog, which) -> {
                KhmerGramQuickReplies.deleteTemplate(context, index);
                refreshList();
                BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_delete, getString(R.string.KhmerGramQuickReplyDeleted)).show();
            });
        }
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void exportTemplates() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        String json = KhmerGramQuickReplies.exportJson(context);
        AndroidUtilities.addToClipboard(json);
        BulletinFactory.of(this).createCopyBulletin(getString(R.string.KhmerGramQuickReplyExportCopied)).show();

        try {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/json");
            share.putExtra(Intent.EXTRA_SUBJECT, "KHGram Quick Replies");
            share.putExtra(Intent.EXTRA_TEXT, json);
            context.startActivity(Intent.createChooser(share, getString(R.string.KhmerGramQuickReplyExport)));
        } catch (Exception ignored) {
        }
    }

    private void showImportDialog() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        final EditText jsonField = new EditText(context);
        jsonField.setHint(getString(R.string.KhmerGramQuickReplyImportHint));
        jsonField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        jsonField.setMinLines(4);
        jsonField.setMaxLines(8);
        jsonField.setGravity(Gravity.TOP | Gravity.START);
        jsonField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        jsonField.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        jsonField.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));

        // Pre-fill from clipboard if it looks like JSON.
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(context);
                if (clip != null) {
                    String s = clip.toString().trim();
                    if (s.startsWith("{") || s.startsWith("[")) {
                        jsonField.setText(s);
                    }
                }
            }
        } catch (Exception ignored) {
        }

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(8));
        container.addView(jsonField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider());
        builder.setTitle(getString(R.string.KhmerGramQuickReplyImport));
        builder.setView(container);
        builder.setPositiveButton(getString(R.string.KhmerGramQuickReplyImportMerge), (dialog, which) -> performImport(jsonField.getText().toString(), false));
        builder.setNeutralButton(getString(R.string.KhmerGramQuickReplyImportReplace), (dialog, which) -> performImport(jsonField.getText().toString(), true));
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void performImport(String json, boolean replace) {
        try {
            int count = KhmerGramQuickReplies.importJson(getContext(), json, replace);
            refreshList();
            BulletinFactory.of(this).createSimpleBulletin(
                R.raw.contact_check,
                LocaleController.formatString(R.string.KhmerGramQuickReplyImported, count)
            ).show();
        } catch (JSONException e) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.KhmerGramQuickReplyImportError)).show();
        }
    }

    private void confirmReset() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider());
        builder.setTitle(getString(R.string.KhmerGramQuickReplyReset));
        builder.setMessage(getString(R.string.KhmerGramQuickReplyResetConfirm));
        builder.setPositiveButton(getString(R.string.Reset), (dialog, which) -> {
            KhmerGramQuickReplies.resetDefaults(context);
            refreshList();
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void startPairingSend() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        final String pin = String.format(java.util.Locale.US, "%06d", new java.security.SecureRandom().nextInt(1000000));
        String json = KhmerGramQuickReplies.exportJson(context);
        BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, getString(R.string.KhmerGramPairingSending)).show();

        KhmerGramBackend.uploadEncryptedQuickReplies(context, json, pin, result -> {
            if (getParentActivity() == null) {
                return;
            }
            if (result == null) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.KhmerGramPairingError)).show();
                return;
            }
            String message = LocaleController.formatString(R.string.KhmerGramPairingSendInfo, result.code, pin);
            AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
            builder.setTitle(getString(R.string.KhmerGramPairingCodeTitle));
            builder.setMessage(message);
            builder.setPositiveButton(getString(R.string.Copy), (d, w) -> {
                AndroidUtilities.addToClipboard("Code: " + result.code + " | PIN: " + pin);
                BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
            });
            builder.setNegativeButton(getString(R.string.Close), null);
            showDialog(builder.create());
        });
    }

    private void showPairingReceiveDialog() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(8));

        final EditText codeField = new EditText(context);
        codeField.setHint(getString(R.string.KhmerGramPairingCodeHint));
        codeField.setSingleLine(true);
        codeField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        codeField.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        codeField.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
        container.addView(codeField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        final EditText pinField = new EditText(context);
        pinField.setHint(getString(R.string.KhmerGramPairingPinHint));
        pinField.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinField.setSingleLine(true);
        pinField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        pinField.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        pinField.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
        container.addView(pinField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider());
        builder.setTitle(getString(R.string.KhmerGramPairingReceive));
        builder.setView(container);
        builder.setPositiveButton(getString(R.string.KhmerGramQuickReplyImportMerge), (d, w) -> performPairingReceive(codeField.getText().toString(), pinField.getText().toString(), false));
        builder.setNeutralButton(getString(R.string.KhmerGramQuickReplyImportReplace), (d, w) -> performPairingReceive(codeField.getText().toString(), pinField.getText().toString(), true));
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void performPairingReceive(String code, String pin, boolean replace) {
        Context context = getParentActivity();
        if (context == null || code.trim().isEmpty() || pin.trim().isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.KhmerGramPairingError)).show();
            return;
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, getString(R.string.KhmerGramPairingReceiving)).show();
        KhmerGramBackend.downloadEncryptedQuickReplies(context, code.trim(), pin.trim(), json -> {
            if (json == null) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.KhmerGramPairingError)).show();
                return;
            }
            performImport(json, replace);
        });
    }
}
