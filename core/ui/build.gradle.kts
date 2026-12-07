plugins {
    alias(libs.plugins.eksoda.android.library)
    alias(libs.plugins.eksoda.android.compose)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.material.icons.extended)
    // openReceiptLink: a receipt page in a Custom Tab (receipt detail, imports).
    implementation(libs.androidx.browser)
}
