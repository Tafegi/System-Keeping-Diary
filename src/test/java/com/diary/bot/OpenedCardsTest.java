package com.diary.bot;

import com.diary.bot.telegram.TelegramMessageGateway;
import com.diary.domain.DiaryEntry;
import com.diary.service.EntryService;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Перевіряє незалежність кількох повідомлень, стан карток і фактичну структуру запиту до Telegram
 * через тестові заміни.
 */
class OpenedCardsTest {
    /**
     * Знімок тестового повідомлення на момент останнього надсилання або редагування.
     *
     * @param text текст, який бачить користувач
     * @param buttons зафіксовані inline-кнопки повідомлення
     */
    record Screen(String text, List<MessageGateway.Button> buttons) {}

    /**
     * Шлюз у пам’яті для перевірки стану Telegram-повідомлень без мережі, з можливістю імітувати відмову
     * редагування.
     */
    static final class Chat implements MessageGateway {
        final Map<Integer, Screen> screens = new HashMap<>();
        final Map<Integer, List<String>> keyboards = new HashMap<>();
        int sequence;
        int textEdits;
        boolean rejectSnapshotButtons;
        String toast;

        /**
         * Записує текстове повідомлення та підписи нижньої клавіатури під одним новим ID.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param text тестовий текст повідомлення
         * @param rows ряди нижньої клавіатури, що надходять зі сценарію
         * @return новий ID повідомлення з нижньою клавіатурою
         */
        @Override public int sendKeyboardRows(long chat, String text, List<List<String>> rows) {
            int id = sendMenu(chat, text, List.of());
            keyboards.put(id, rows.stream().flatMap(List::stream).toList());
            return id;
        }
        /**
         * Видає новий тестовий ID і зберігає текст та копію списку inline-кнопок.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param text тестовий текст повідомлення
         * @param buttons inline-кнопки у порядку відображення
         * @return новий тестовий ID меню
         */
        @Override public int sendMenu(long chat, String text, List<Button> buttons) {
            screens.put(++sequence, new Screen(text, List.copyOf(buttons)));
            return sequence;
        }
        /**
         * Замінює текст і кнопки наявного повідомлення, зберігаючи його ID. Рахує редагування тексту й
         * відхиляє використання невідомого ID.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param id ідентифікатор тестового запису або повідомлення
         * @param text тестовий текст повідомлення
         * @param buttons inline-кнопки у порядку відображення
         * @return той самий ID повідомлення після редагування
         */
        @Override public int editMenu(long chat, int id, String text, List<Button> buttons) {
            assertTrue(screens.containsKey(id));
            screens.put(id, new Screen(text, List.copyOf(buttons)));
            textEdits++;
            return id;
        }
        /**
         * Змінює лише inline-кнопки, залишаючи текст. За відповідного прапорця імітує відмову оновлення
         * кнопок попередньої картки.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param id ідентифікатор тестового запису або повідомлення
         * @param buttons inline-кнопки у порядку відображення
         */
        @Override public void editButtons(long chat, int id, List<Button> buttons) {
            assertFalse(keyboards.containsKey(id));
            if (rejectSnapshotButtons && buttons.stream().anyMatch(b -> "snapshot:actions".equals(b.data()))) {
                throw new IllegalStateException("The previous card cannot be edited");
            }
            screens.put(id, new Screen(screens.get(id).text(), List.copyOf(buttons)));
        }
        /**
         * Прибирає тестове повідомлення за ID без зміни інших екранів або записів у сховищі.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param id ідентифікатор тестового запису або повідомлення
         */
        @Override public void hideMessage(long chat, int id) { screens.remove(id); }
        /**
         * Записує останню коротку відповідь на натискання для подальших асертів.
         *
         * @param id ID запиту Telegram, не використовується тестовою реалізацією
         * @param hint текст відповіді на натискання або {@code null}, якщо підказки немає
         */
        @Override public void answerCallback(String id, String hint) { toast = hint; }
        /**
         * Завершує тест помилкою, якщо сценарій несподівано надсилає окреме просте повідомлення.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param text тестовий текст повідомлення
         */
        @Override public void sendText(long chat, String text) { fail("Зайве повідомлення: " + text); }
        /**
         * Завершує тест помилкою, якщо сценарій намагається надіслати файл замість очікуваної дії з карткою.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param file файл, надсилання якого цей сценарій не очікує
         */
        @Override public void sendFile(long chat, Path file) { fail(); }
        /**
         * Завершує тест помилкою, якщо сценарій використовує цей спосіб надсилання клавіатури замість
         * підтриманих операцій.
         *
         * @param chat ID чату з виклику шлюзу; тестова реалізація зберігає екрани за ID повідомлень
         * @param text тестовий текст повідомлення
         * @param labels підписи нижньої клавіатури для несподіваного виклику
         */
        @Override public void sendTextWithButtons(long chat, String text, String... labels) { fail(); }

        /**
         * Знаходить callback-дані за підписом у конкретному повідомленні й передає їх до меню разом із
         * текстом цього екрана.
         *
         * @param menu справжній обробник меню, якому передається натискання
         * @param id ідентифікатор тестового запису або повідомлення
         * @param label видимий підпис кнопки, яку потрібно натиснути або знайти
         */
        void click(EntryMenu menu, int id, String label) {
            Screen screen = screens.get(id);
            String data = screen.buttons().stream().filter(b -> label.equals(b.text()))
                    .findFirst().orElseThrow().data();
            menu.callback(9, 9, id, screen.text(), "tap", data);
        }
    }

    /**
     * Перехоплює запит картки до Telegram-клієнта. Перевіряє дослівний текст зі спецсимволами, точні
     * UTF-16 межі жирної назви й групування кнопок за рядками.
     */
    @Test
    void telegramReceivesLiteralTitleWithBoldEntityAndCorrectInlineRows() {
        var sent = new java.util.concurrent.atomic.AtomicReference<org.telegram.telegrambots.meta.api.methods.send.SendMessage>();
        var client = mock(org.telegram.telegrambots.meta.generics.TelegramClient.class, call -> {
            if (call.getArguments().length == 1 && call.getArgument(0) instanceof org.telegram.telegrambots.meta.api.methods.send.SendMessage request) {
                sent.set(request);
                var result = new org.telegram.telegrambots.meta.api.objects.message.Message();
                result.setMessageId(17);
                return result;
            }
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
        });
        var gateway = new TelegramMessageGateway(client);
        String title = "📓 <Весна & літо>";
        String text = title + "\n📁 Папка: Без папки\n\n<&> _текст_";
        assertEquals(17, gateway.card(9, null, text, 0, title.length(), List.of(
                new MessageGateway.Button("← Попередня", "prev"),
                new MessageGateway.Button("Наступна →", "next", true),
                new MessageGateway.Button("⚙️ Дії", "actions"))));
        assertEquals(text, sent.get().getText());
        var entity = sent.get().getEntities().getFirst();
        assertEquals("bold", entity.getType());
        assertEquals(0, entity.getOffset());
        assertEquals(title.length(), entity.getLength());
        var keyboard = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) sent.get().getReplyMarkup();
        assertEquals(List.of(2, 1), keyboard.getKeyboard().stream().map(List::size).toList());
    }

    /**
     * Будує запис для показу картки з переданими ID, заголовком і тілом та фіксованими рештою полів.
     *
     * @param id ідентифікатор тестового запису або повідомлення
     * @param title тестова назва запису
     * @param body повний опис тестового запису
     * @return підготовлений тестовий запис
     */
    private static DiaryEntry entry(long id, String title, String body) {
        return new DiaryEntry.Builder().id(id).userId(9).title(title).content(body)
                .date(LocalDate.of(2026, 12, 8)).build();
    }

    /**
     * Повторює натискання старої кнопки «Записи». Перевіряє, що попередній запит і вибір періоду
     * прибрані, а нове повідомлення та його кнопки доступні.
     */
    @Test
    void repeatEntriesButtonRemovesOnlyPreviousRequestAndPeriodPicker() {
        var chat = new Chat();
        var menu = new EntryMenu(mock(EntryService.class), chat);
        int first = chat.sendMenu(9, "Записи", List.of());
        var request = new IncomingMessage(9, 9, "Записи", first);
        menu.navigate(request, () -> menu.execute(request));
        int picker = chat.sequence;
        int second = chat.sendMenu(9, "Записи", List.of());
        var repeat = new IncomingMessage(9, 9, "Записи", second);
        menu.navigate(repeat, () -> menu.execute(repeat));
        assertFalse(chat.screens.containsKey(first));
        assertFalse(chat.screens.containsKey(picker));
        assertTrue(chat.screens.containsKey(second));
        assertTrue(chat.screens.get(chat.sequence).buttons().stream().anyMatch(b -> b.text().equals("Період")));
    }

    /**
     * Порівнює закриття меню, списку та картки. Лише меню або список прибирає пов’язаний запит «Записи»,
     * а звичайна картка його не чіпає.
     */
    @Test
    void closingMenuOrListRemovesItsRequestButClosingCardKeepsIt() {
        var chat = new Chat();
        var service = mock(EntryService.class);
        var menu = new EntryMenu(service, chat);
        var entry = entry(10, "Ранок", "Текст");
        when(service.findPage(9, 1, 0, 6)).thenReturn(List.of(entry));
        when(service.findById(10, 9)).thenReturn(Optional.of(entry));
        int request = chat.sendMenu(9, "Записи", List.of());
        var first = new IncomingMessage(9, 9, "Записи", request);
        menu.navigate(first, () -> menu.execute(first));
        chat.click(menu, chat.sequence, "Період");
        chat.click(menu, chat.sequence, "Закрити меню");
        assertFalse(chat.screens.containsKey(request));

        request = chat.sendMenu(9, "Записи", List.of());
        var second = new IncomingMessage(9, 9, "Записи", request);
        menu.navigate(second, () -> menu.execute(second));
        int list = chat.sequence;
        chat.click(menu, list, "Період");
        chat.click(menu, list, "За сьогодні");
        chat.click(menu, list, "Ранок");
        assertTrue(chat.screens.get(chat.sequence).text().contains("Створено: "));
        assertFalse(chat.screens.get(chat.sequence).text().contains("Остання зміна:"));
        assertFalse(chat.screens.get(chat.sequence).buttons().stream().anyMatch(b -> b.text().equals("Прибрати")));
        chat.click(menu, chat.sequence, "⚙️ Дії");
        chat.click(menu, chat.sequence, "Сховати з чату");
        assertTrue(chat.screens.containsKey(request));
        chat.click(menu, list, "Прибрати");
        assertFalse(chat.screens.containsKey(request));
    }

    /**
     * Імітує відмову Telegram редагувати кнопки старої картки після запису в БД. Перевіряє єдине
     * оновлення, нову картку, відновлену клавіатуру й завершення чернетки.
     */
    @Test
    void savedUpdateStillShowsNewCardWhenEditingPreviousButtonsFails() {
        var service = mock(EntryService.class);
        var chat = new Chat();
        var menu = new EntryMenu(service, chat);
        var previous = entry(10, "Ранок", "Попередній опис");
        var updated = entry(10, "Ранок", "Новий опис");
        when(service.findById(10, 9)).thenReturn(Optional.of(previous), Optional.of(updated));
        when(service.updateEntry(10, 9, "Ранок", "Новий опис")).thenReturn(true);

        menu.startUpdate(new IncomingMessage(9, 9, "/edit"), 10, "Ранок", "Новий опис");
        int oldCard = 1;
        int draftPrompt = chat.sequence;
        chat.rejectSnapshotButtons = true;
        chat.click(menu, draftPrompt, "Зберегти");

        verify(service, times(1)).updateEntry(10, 9, "Ранок", "Новий опис");
        assertTrue(chat.screens.get(oldCard).text().contains("Попередній опис"));
        String newestCard = chat.screens.get(chat.sequence).text();
        assertEquals("Запис оновлено.", chat.screens.get(chat.sequence - 1).text());
        assertTrue(newestCard.contains("Новий опис"));
        assertFalse(chat.screens.containsKey(draftPrompt));
        assertTrue(chat.keyboards.get(chat.sequence - 1).contains(FolderMenu.BUTTON));
        assertFalse(menu.handleText(new IncomingMessage(9, 9, "Після збереження")));
        assertNull(chat.toast);
    }

    /**
     * Відкриває кілька повідомлень і переходить між списками, картками та чернеткою. Перевіряє збереження
     * сторінки читання й те, що приховування прибирає лише вибрану картку без запису чи видалення в БД.
     */
    @Test
    void cardsSurviveNavigationAndOnlyChosenMessageIsHidden() {
        var service = mock(EntryService.class);
        var chat = new Chat();
        var menu = new EntryMenu(service, chat);
        var first = entry(10, "Ранок", "а".repeat(1800) + "Кінець опису");
        var second = entry(11, "Вечір", "Другий опис");
        when(service.findPage(9, 1, 0, 6)).thenReturn(List.of(first, second));
        when(service.findById(10, 9)).thenReturn(Optional.of(first));
        when(service.findById(11, 9)).thenReturn(Optional.of(second));

        menu.execute(new IncomingMessage(9, 9, "Записи"));
        chat.click(menu, 2, "Період");
        chat.click(menu, 2, "За сьогодні");
        chat.click(menu, 2, "Ранок");
        assertTrue(chat.screens.containsKey(2));
        assertTrue(chat.keyboards.get(1).contains(FolderMenu.BUTTON));
        chat.click(menu, 3, "Наступна →");
        String page = chat.screens.get(3).text();
        assertTrue(page.endsWith("Кінець опису\n\nСторінка 2 з 2"));
        chat.click(menu, 3, "⚙️ Дії");
        chat.click(menu, 3, "Закрити дії");
        assertEquals(page, chat.screens.get(3).text());
        chat.click(menu, 2, "Вечір");
        chat.click(menu, 4, "⚙️ Дії");
        chat.click(menu, 4, "Сховати з чату");
        assertFalse(chat.screens.containsKey(4));
        assertTrue(chat.screens.containsKey(2));
        chat.click(menu, 3, "⚙️ Дії");
        chat.click(menu, 3, "✏️ Редагувати");
        chat.click(menu, 3, "Назад");
        assertEquals(page, chat.screens.get(3).text());
        chat.click(menu, 3, "✏️ Редагувати");
        chat.click(menu, 3, "Змінити опис");
        assertEquals(page, chat.screens.get(3).text());
        menu.handleText(new IncomingMessage(9, 9, "Чернетка"));
        var starts = new int[1];
        menu.navigate(new IncomingMessage(9, 9, "/start"), () -> starts[0]++);
        chat.click(menu, chat.sequence, "Продовжити запис");
        assertEquals(0, starts[0]);
        assertTrue(menu.handleText(new IncomingMessage(9, 9, "частина")));
        menu.navigate(new IncomingMessage(9, 9, "/start"), () -> starts[0]++);
        chat.click(menu, chat.sequence, "Відкинути чернетку");
        assertEquals(1, starts[0]);
        assertFalse(menu.handleText(new IncomingMessage(9, 9, "текст")));
        assertEquals(page, chat.screens.get(3).text());
        verify(service, never()).deleteEntry(anyLong(), anyLong());
        verify(service, never()).changeContent(anyLong(), anyLong(), anyString());
        var restarted = new EntryMenu(service, chat);
        chat.click(restarted, 3, "⚙️ Дії");
        chat.click(restarted, 3, "Сховати з чату");
        assertFalse(chat.screens.containsKey(3));
    }
}
