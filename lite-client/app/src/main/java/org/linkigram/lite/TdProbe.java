package org.linkigram.lite;

/** Only the two synchronous TDLib metadata requests. No client ID is needed. */
final class TdProbe {
    interface Execute {
        String read(String request) throws Exception;
    }

    static String check(Execute execute, String version, String revision) {
        try {
            String actual = execute.read("{\"@type\":\"getOption\",\"name\":\"version\"}");
            if (!version.equals(actual)) return "Ошибка: версия TDLib не подтверждена.";
            String commit = execute.read("{\"@type\":\"getOption\",\"name\":\"commit_hash\"}");
            if (!revision.equals(commit)) return "Ошибка: сборка TDLib не совпадает с ожидаемой.";
            return "TDLib " + actual + " · " + commit.substring(0, 8) + "\nJNI работает";
        } catch (LinkageError error) {
            return "Ошибка загрузки JNI. Проверь архитектуру устройства и версию Android.";
        } catch (Exception error) {
            return "Ошибка: не удалось прочитать ответ TDLib.";
        }
    }

    private TdProbe() { }
}
