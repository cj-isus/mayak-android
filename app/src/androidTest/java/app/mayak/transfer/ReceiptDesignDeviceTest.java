package app.mayak.transfer;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import java.nio.charset.StandardCharsets;
import java.util.function.Predicate;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 29)
public final class ReceiptDesignDeviceTest {
    private static final Instrumentation DEVICE = InstrumentationRegistry.getInstrumentation();

    @Test public void invalidRegistryCodeStaysEditableWithItsLabelAndError() {
        String title = "Передача для проверки ключа";
        try (Journal journal = new Journal(DEVICE.getTargetContext())) {
            long id = journal.add(Channel.QR, title, 64, 1240, true, "Принято");
            try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
                screen.onActivity(a -> {
                    clickLabel(a.findViewById(android.R.id.content), "История");
                    assertNull(text(a.findViewById(android.R.id.content), "Проверка ДЗ №3"));
                    clickLabel(a.findViewById(android.R.id.content), title);
                });
                DEVICE.waitForIdleSync();
                screen.onActivity(a -> clickLabel(dialog(title), "В онлайн-реестр"));
                DEVICE.waitForIdleSync();
                screen.onActivity(a -> {
                    View gate = dialog("Квитанция в реестр");
                    TextView label = text(gate, "Код записи команды");
                    assertNotNull(label);
                    EditText key = gate.findViewById(label.getLabelFor());
                    assertNotNull(key);
                    key.setText("abc");
                    clickLabel(gate, "Сохранить");
                    assertTrue(key.isShown());
                    assertEquals("abc", key.getText().toString());
                    String problem = a.getString(R.string.receipt_invalid_key);
                    TextView inline = text(gate, problem);
                    assertNotNull(inline);
                    assertTrue(inline.isShown());
                    assertTrue(key.hasFocus());
                    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, inline.getAccessibilityLiveRegion());
                    var invalid = key.createAccessibilityNodeInfo();
                    assertTrue(invalid.isContentInvalid());
                    assertEquals(problem, invalid.getError().toString());
                    key.setText("abcd");
                    assertFalse(inline.isShown());
                    assertFalse(key.createAccessibilityNodeInfo().isContentInvalid());
                });
            } finally {
                journal.getWritableDatabase().delete("attempts", "_id = ?", new String[]{Long.toString(id)});
            }
        }
    }

    @Test public void emptyChannelCanReturnToAllAndSamplesShowRealDenominator() {
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            screen.onActivity(a -> {
                clickLabel(a.findViewById(android.R.id.content), "История");
                clickLabel(a.findViewById(android.R.id.content), "Учебные");
                clickLabel(a.findViewById(android.R.id.content), "QR+звук");
                assertNotNull(text(a.findViewById(android.R.id.content), "Нет записей по этому каналу"));
                clickLabel(a.findViewById(android.R.id.content), "Показать все способы");
                assertNotNull(text(a.findViewById(android.R.id.content), "маршрут.txt"));
                clickLabel(a.findViewById(android.R.id.content), "Метрики");
                View metrics = a.findViewById(android.R.id.content);
                assertNotNull(text(metrics, "Подтверждено 5 из 6"));
                assertNotNull(text(metrics, "Приём кода A5"));
            });
        }
    }

    @Test public void clippedReceiptOpensTheCompleteSelectableMessage() {
        String message = String.join("\n", "Первая строка", "2", "3", "4", "5", "6", "7", "Последняя строка");
        Protocol.Payload payload = new Protocol.Payload(Protocol.Kind.TEXT, "", message.getBytes(StandardCharsets.UTF_8));
        long[] entry = {0};
        try (Journal journal = new Journal(DEVICE.getTargetContext())) {
            try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
                screen.onActivity(a -> {
                    a.sessionEvents(SystemClock.uptimeMillis()).received(payload, 3415);
                    Journal.Attempt recorded = journal.list(1).get(0);
                    assertEquals(3415, recorded.duration());
                    assertEquals(payload.bytes.length, recorded.bytes());
                    entry[0] = recorded.id();
                });
                DEVICE.waitForIdleSync();
                screen.onActivity(a -> clickLabel(a.findViewById(android.R.id.content), "Прочитать целиком"));
                DEVICE.waitForIdleSync();
                screen.onActivity(a -> {
                    View read = dialog("Текст сообщения");
                    TextView full = read.findViewById(android.R.id.message);
                    assertEquals(message, full.getText().toString());
                    assertTrue(full.isTextSelectable());
                });
            } finally {
                if (entry[0] != 0) journal.getWritableDatabase().delete("attempts", "_id = ?",
                        new String[]{Long.toString(entry[0])});
            }
        }
    }

    private static void clickLabel(View root, String name) {
        View target = find(root, view -> name.contentEquals(
                view.getContentDescription() == null ? "" : view.getContentDescription()) && view.isClickable());
        if (target == null) target = text(root, name);
        assertNotNull(name, target);
        while (!target.isClickable() && target.getParent() instanceof View parent) target = parent;
        assertTrue(name, target.isShown() && target.isEnabled() && target.performClick());
    }

    private static View dialog(String title) {
        // A receipt has the same title on its history row and in the dialog.
        // The activity may be the first window returned by WindowInspector.
        for (View root : WindowInspector.getGlobalWindowViews()) {
            if (root.findViewById(android.R.id.button1) != null && text(root, title) != null) return root;
        }
        throw new AssertionError("Missing dialog " + title);
    }

    private static TextView text(View root, String value) {
        return (TextView) find(root, view -> view instanceof TextView text && value.contentEquals(text.getText()));
    }

    private static View find(View view, Predicate<View> match) {
        if (match.test(view)) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), match);
                if (found != null) return found;
            }
        }
        return null;
    }
}
