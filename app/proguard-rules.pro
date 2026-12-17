# Rimuove i controlli runtime di Kotlin sui parametri (meno codice)
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkParameterIsNotNull(...);
    static void checkNotNullParameter(...);
    static void checkNotNullExpressionValue(...);
    static void checkExpressionValueIsNotNull(...);
}
