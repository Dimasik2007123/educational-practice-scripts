# КТ4: Java и PostgreSQL

Консольная программа выполняет поиск объектов, бронирование, оформление сделки, регистрацию акта, выдачу кода ключей и отчёт по продажам. Данные читаются из PostgreSQL; результаты изменяющих операций сохраняются в базе и доступны после перезапуска. Процедурная версия КТ2 и набор JSON сохранены в репозитории для сравнения.

## Требования

- JDK 17 или новее; проверено на JDK 24.0.1.
- PostgreSQL 15 или новее с доступным расширением `btree_gist`; проверено на PostgreSQL 18.4.
- Maven 3.9; проверено на 3.9.11. Maven загружает JDBC-драйвер `org.postgresql:postgresql:42.7.13` и необходимые зависимости. При первом запуске нужен доступ к Maven Central либо заранее заполненный локальный кэш.
- Пользователь PostgreSQL должен иметь права создать базы и установить `btree_gist`. Для интеграционных тестов нужны права на создание и удаление собственной временной схемы в тестовой базе.

Команды ниже выполняются **из корня проекта**, в PowerShell на Windows. Пути PostgreSQL и имя пользователя при необходимости измените.

## 1. Создание баз и исходные данные

Создавайте отдельные пустые базы. Если база уже существует и содержит нужные данные, не выполняйте создание и загрузку повторно: скрипты не предназначены для перезаписи существующей базы.

```powershell
$kt4PgBin = 'C:\Program Files\PostgreSQL\18\bin'
$env:PGPASSWORD = Read-Host 'Пароль PostgreSQL'
& "$kt4PgBin\createdb.exe" -h localhost -p 5432 -U postgres -w educational_practice_kt4
& "$kt4PgBin\createdb.exe" -h localhost -p 5432 -U postgres -w educational_practice_kt4_test
& "$kt4PgBin\psql.exe" -h localhost -p 5432 -U postgres -w -d educational_practice_kt4 -v ON_ERROR_STOP=1 -f db/schema.sql
& "$kt4PgBin\psql.exe" -h localhost -p 5432 -U postgres -w -d educational_practice_kt4 -v ON_ERROR_STOP=1 -f db/seed.sql
Remove-Item Env:PGPASSWORD
```

`schema.sql` создаёт 15 таблиц и ограничения, включая запрет пересечения активных броней через `EXCLUDE`. `seed.sql` загружает исходный демонстрационный набор КТ3. Отдельная тестовая база может оставаться пустой: тесты сами создают временную схему и загружают в неё скрипты.

## 2. Настройка подключения

Перед запуском укажите параметры в переменных окружения текущего терминала:

```powershell
$env:KT4_DB_URL = 'jdbc:postgresql://localhost:5432/educational_practice_kt4'
$env:KT4_TEST_DB_URL = 'jdbc:postgresql://localhost:5432/educational_practice_kt4_test'
$env:KT4_DB_USER = 'postgres'
$env:KT4_DB_PASSWORD = Read-Host 'Пароль PostgreSQL'
```

Не записывайте настоящие пароли в репозиторий. Локально можно создать в корне проекта игнорируемый Git файл `.env.kt4` с этими четырьмя ключами в формате `КЛЮЧ=значение`, затем загрузить его в текущий процесс командой `. ./src/java/load-env.ps1`. Файл с паролем не включается в архив или репозиторий.

## 3. Сборка и запуск

```powershell
mvn -f src/java/pom.xml package
$kt4Driver = Join-Path $env:USERPROFILE '.m2\repository\org\postgresql\postgresql\42.7.13\postgresql-42.7.13.jar'
$kt4Classpath = "src/java/target/classes;$kt4Driver"
java -cp $kt4Classpath Main help
java -cp $kt4Classpath Main search 2026-10-13
java -cp $kt4Classpath Main search - city=Москва min_price=7000000 max_price=8500000
java -cp $kt4Classpath Main report 2026-01-01 2026-10-13
```

Приведён стандартный путь локального репозитория Maven. Если в настройках Maven задан другой `localRepository`, укажите расположение драйвера из него. В Linux/macOS разделитель элементов `classpath` — `:` вместо `;`.

На данных из `seed.sql` поиск по доступности возвращает идентификаторы `[1, 3, 6]`, поиск по городу и цене — `[1, 2, 3, 4]`, а отчёт — одну сделку на 9 000 000 рублей. Критерий доступности проверяет период от даты начала до даты начала плюс 14 дней включительно. Вместо даты укажите `-`, чтобы искать без проверки доступности. Дополнительные фильтры задаются как `имя=значение`: `floor`, `rooms_count`, `city`, `min_price`, `max_price`, `min_area`, `max_area`, `type_id`, `real_estate_status_id`, `construction_status_id`, `min_completion_date`, `max_completion_date`. Значения с пробелами заключайте в кавычки, например `"city=Нижний Новгород"`.

## 4. Пример изменяющих операций

Выполняйте пример по порядку на базе с исходными данными; операции сохраняют результат и повторный запуск с теми же объектами будет отклонён:

```powershell
java -cp $kt4Classpath Main book 1 1 1 2026-10-13
java -cp $kt4Classpath Main sale 1 1 1 2026-10-13 1:8000000 3:7000000
java -cp $kt4Classpath Main certificate 2 2026-10-13
java -cp $kt4Classpath Main keys 2 2026-10-13 1
java -cp $kt4Classpath Main report 2026-01-01 2026-10-13
```

Ожидается бронь № 4, сделка № 2 на 15 000 000 рублей, акт № 2 и случайный шестизначный код. Итоговый отчёт содержит две сделки на 24 000 000 рублей. Каждая команда — отдельный запуск Java; сохранность можно проверить после повторного запуска отчёта или запросами `db/queries.sql`.

## 5. Проверки

```powershell
New-Item -ItemType Directory -Force -Path build/kt4-tests | Out-Null
javac -encoding UTF-8 -cp $kt4Classpath -d build/kt4-tests tests/IntegrationVerification.java
java -cp "build/kt4-tests;$kt4Classpath" IntegrationVerification
java -cp $kt4Classpath Verification src/java/data.json
```

`IntegrationVerification` создаёт собственную схему со случайным именем в `KT4_TEST_DB_URL`, загружает `schema.sql` и `seed.sql`, выполняет сценарии на настоящей БД и удаляет только созданную им схему. Он не сбрасывает прикладную базу. Фактический протокол — `tests/test_cases.md`, полный вывод одного из прогонов — `tests/test_run.txt`. `Verification` дополнительно проверяет прежнюю реализацию на JSON в памяти.

Ручная проверка сохранённых данных:

```powershell
$env:PGPASSWORD = Read-Host 'Пароль PostgreSQL'
& "$kt4PgBin\psql.exe" -h localhost -p 5432 -U postgres -w -d educational_practice_kt4 -v ON_ERROR_STOP=1 -f db/queries.sql
Remove-Item Env:PGPASSWORD
```

## Устройство и ограничения

`Main` разбирает команды; `PostgresRepository` отвечает за JDBC и транзакции. Существующие предметные классы содержат правила операций. Поиск и отчёт выполняют параметризованные SQL-запросы. Для изменяющих операций репозиторий загружает состояние таблиц, применяет правила классов и записывает изменения в одной транзакции; откат отменяет все записи. Операции приложения сериализуются транзакционной advisory-блокировкой, а PostgreSQL дополнительно запрещает пересечение активных броней ограничением `EXCLUDE`.

Деньги — положительные целые рубли типа `bigint`, даты — `YYYY-MM-DD`. Загрузка всех таблиц для изменяющих операций удобна для учебного прототипа, но плохо масштабируется; для промышленной системы нужны более узкие запросы и отдельные блокировки по объектам. Прямые изменения БД в обход программы должны соблюдать её остальные бизнес-правила. Тестовые данные и консольный интерфейс не предназначены для эксплуатации с реальными персональными данными.
