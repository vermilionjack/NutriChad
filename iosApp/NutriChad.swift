import SwiftUI
import NutriChadShared

private let storageKey = "manualDiary.v1"
private func diaryDay(_ date: Date) -> String {
    let formatter = DateFormatter()
    formatter.calendar = Calendar(identifier: .gregorian)
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.timeZone = .current
    formatter.dateFormat = "yyyy-MM-dd"
    return formatter.string(from: date)
}
private let labels = ["ккал", "Белки", "Жиры", "Углеводы"]

@main struct NutriChadApp: App {
    var body: some Scene { WindowGroup { DiaryView() } }
}

private struct DiaryView: View {
    @State private var diary = ManualDiary(saved: UserDefaults.standard.string(forKey: storageKey))
    @State private var day = Date()
    @State private var editing: ManualRow?
    @State private var showEditor = false
    @State private var showGoals = false
    private var dayKey: String { diaryDay(day) }
    private var rows: [ManualRow] { diary.rows(day: dayKey) }
    private func persist() {
        let saved = diary.save()
        UserDefaults.standard.set(saved, forKey: storageKey)
        diary = ManualDiary(saved: saved)
    }
    var body: some View {
        NavigationStack {
            List {
                Section {
                    DatePicker("День", selection: $day, displayedComponents: .date)
                    ForEach(0..<4) { i in
                        HStack {
                            Text(labels[i]); Spacer()
                            Text(AppleDecimalKt.manualTotal(diary: diary, day: dayKey, index: Int32(i)))
                                .monospacedDigit()
                            let goal = diary.goal(index: Int32(i))
                            if !goal.isEmpty { Text("/ \(goal)").foregroundStyle(.secondary) }
                        }
                    }
                }
                Section("Дневник") {
                    if rows.isEmpty { Text("Пока нет записей").foregroundStyle(.secondary) }
                    ForEach(rows, id: \.id) { row in
                        Button {
                            editing = row; showEditor = true
                        } label: {
                            HStack { Text(row.name); Spacer(); Text("\(row.amount) \(row.unit)").foregroundStyle(.secondary) }
                        }
                        .buttonStyle(.plain)
                        .swipeActions { Button("Удалить", role: .destructive) { if diary.remove(id: row.id) == nil { persist() } } }
                    }
                }
            }
            .navigationTitle("NutriChad")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Цели") { showGoals = true } }
                ToolbarItem(placement: .topBarTrailing) { Button { editing = nil; showEditor = true } label: { Image(systemName: "plus") } }
            }
            .sheet(isPresented: $showEditor) {
                EntryEditor(row: editing) { form in
                    let now = Date()
                    let iso = ISO8601DateFormatter()
                    iso.timeZone = .current
                    iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
                    if let error = diary.put(id: form.id, batchId: UUID().uuidString, entryId: UUID().uuidString,
                        productId: UUID().uuidString, day: dayKey, ms: Int64(now.timeIntervalSince1970*1000),
                        zone: TimeZone.current.identifier, offsetSeconds: Int32(TimeZone.current.secondsFromGMT(for: now)),
                        iso: iso.string(from: now), name: form.name, amount: form.amount, unit: form.unit,
                        kcal: form.kcal, protein: form.protein, fat: form.fat, carbs: form.carbs) { return error }
                    persist(); return nil
                }
            }
            .sheet(isPresented: $showGoals) {
                GoalsEditor(values: (0..<4).map { diary.goal(index: Int32($0)) }) { g in
                    if let error = diary.setGoals(kcal: g[0], protein: g[1], fat: g[2], carbs: g[3]) { return error }
                    persist(); return nil
                }
            }
        }
        .tint(Color(red: 0.98, green: 0.74, blue: 0.18)) // existing Gruvbox accent
        .preferredColorScheme(.dark)
    }
}

private struct FormValues {
    var id: String?
    var name = "", amount = "100", unit = "г", kcal = "", protein = "", fat = "", carbs = ""
    init(_ row: ManualRow?) {
        if let row { id = row.id; name = row.name; amount = row.amount; unit = row.unit
            kcal = row.kcal; protein = row.protein; fat = row.fat; carbs = row.carbs }
    }
}
private struct EntryEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var form: FormValues
    @State private var error: String?
    let save: (FormValues) -> String?
    init(row: ManualRow?, save: @escaping (FormValues) -> String?) {
        _form = State(initialValue: FormValues(row)); self.save = save
    }
    var body: some View {
        NavigationStack {
            Form {
                TextField("Название", text: $form.name)
                TextField("Количество", text: $form.amount).keyboardType(.decimalPad)
                Picker("Единица", selection: $form.unit) { ForEach(["г", "мл", "порц."], id: \.self) { Text($0) } }
                Section(form.unit == "порц." ? "На порцию" : "На 100 \(form.unit)") {
                    TextField(labels[0], text: $form.kcal).keyboardType(.decimalPad)
                    TextField(labels[1], text: $form.protein).keyboardType(.decimalPad)
                    TextField(labels[2], text: $form.fat).keyboardType(.decimalPad)
                    TextField(labels[3], text: $form.carbs).keyboardType(.decimalPad)
                    Text("Пустое поле = неизвестно, не ноль.").font(.caption)
                }
                if let error { Text(error).foregroundStyle(.red) }
            }
            .navigationTitle(form.id == nil ? "Добавить" : "Редактировать")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Сохранить") { error = save(form); if error == nil { dismiss() } } }
            }
        }
    }
}
private struct GoalsEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var values: [String]
    @State private var error: String?
    let save: ([String]) -> String?
    init(values: [String], save: @escaping ([String]) -> String?) {
        _values = State(initialValue: values); self.save = save
    }
    var body: some View {
        NavigationStack {
            Form {
                ForEach(0..<4) { i in TextField(labels[i], text: $values[i]).keyboardType(.decimalPad) }
                if let error { Text(error).foregroundStyle(.red) }
            }
            .navigationTitle("Цели")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Сохранить") { error = save(values); if error == nil { dismiss() } } }
            }
        }
    }
}
