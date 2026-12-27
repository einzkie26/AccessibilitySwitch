package com.accessibilityswitch.widget

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.accessibilityswitch.widget.databinding.ActivityAppPickerBinding
import com.accessibilityswitch.widget.guard.BankingAutoGuardService
import com.accessibilityswitch.widget.guard.SharedPrefsBankingGuardPreferences
import java.util.concurrent.Executors

class AppPickerActivity : AppCompatActivity() {

    private data class LaunchableApp(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
        val looksLikeBanking: Boolean,
    )

    private lateinit var binding: ActivityAppPickerBinding
    private lateinit var guardPrefs: SharedPrefsBankingGuardPreferences

    private val executor = Executors.newSingleThreadExecutor()
    private val allApps = ArrayList<LaunchableApp>()
    private val selectedPackages = LinkedHashSet<String>()
    private lateinit var adapter: AppPickerAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        guardPrefs = SharedPrefsBankingGuardPreferences(this)
        selectedPackages.addAll(guardPrefs.getProtectedPackages())
        updateSelectedCountLabel()

        adapter = AppPickerAdapter(
            selectedPackages = selectedPackages,
            onToggle = { pkg ->
                if (pkg in selectedPackages) {
                    selectedPackages.remove(pkg)
                } else {
                    selectedPackages.add(pkg)
                }
                updateSelectedCountLabel()
            },
        )

        binding.appsRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.appsRecyclerView.adapter = adapter

        binding.searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnSaveApps.setOnClickListener {
            guardPrefs.setProtectedPackages(selectedPackages)
            BankingAutoGuardService.syncRunningState(this)
            val count = selectedPackages.size
            val msg = if (count == 1) {
                "Saved 1 banking app"
            } else {
                "Saved $count banking apps"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            finish()
        }

        loadInstalledApps()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun loadInstalledApps() {
        binding.loadingProgress.visibility = View.VISIBLE
        binding.emptyAppsText.visibility = View.GONE

        executor.execute {
            val pm = packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            }

            val byPkg = LinkedHashMap<String, LaunchableApp>()
            resolved.forEach { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@forEach
                if (pkg == packageName || pkg in byPkg) return@forEach
                val label = ri.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: pkg
                val icon = try {
                    ri.loadIcon(pm)
                } catch (_: Exception) {
                    null
                }
                byPkg[pkg] = LaunchableApp(
                    packageName = pkg,
                    label = label,
                    icon = icon,
                    looksLikeBanking = looksLikeBankingApp(label, pkg),
                )
            }

            val sorted = byPkg.values.sortedWith(
                compareByDescending<LaunchableApp> { it.packageName in selectedPackages }
                    .thenByDescending { it.looksLikeBanking }
                    .thenBy { it.label.lowercase() },
            )

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps.clear()
                allApps.addAll(sorted)
                binding.loadingProgress.visibility = View.GONE
                applyFilter(binding.searchEditText.text?.toString().orEmpty())
            }
        }
    }

    private fun applyFilter(query: String) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        adapter.submitList(filtered)
        binding.emptyAppsText.visibility = if (filtered.isEmpty() && allApps.isNotEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun updateSelectedCountLabel() {
        val count = selectedPackages.size
        binding.pickerSubtitle.text = when (count) {
            0 -> "Select banking apps to auto-pause accessibility"
            1 -> "1 banking app selected"
            else -> "$count banking apps selected"
        }
    }

    private fun looksLikeBankingApp(label: String, packageName: String): Boolean {
        val combined = "$label $packageName".lowercase()
        return BANKING_KEYWORDS.any { combined.contains(it) }
    }

    private class AppPickerAdapter(
        private val selectedPackages: Set<String>,
        private val onToggle: (String) -> Unit,
    ) : RecyclerView.Adapter<AppPickerAdapter.AppViewHolder>() {

        private var items: List<LaunchableApp> = emptyList()

        fun submitList(newItems: List<LaunchableApp>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_app_row, parent, false)
            return AppViewHolder(view)
        }

        override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
            val item = items[position]
            holder.icon.setImageDrawable(item.icon)
            holder.name.text = item.label
            holder.pkg.text = item.packageName
            holder.checkbox.isChecked = item.packageName in selectedPackages

            holder.itemView.setOnClickListener {
                onToggle(item.packageName)
                notifyItemChanged(holder.bindingAdapterPosition)
            }
        }

        override fun getItemCount(): Int = items.size

        class AppViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val icon: ImageView = itemView.findViewById(R.id.appIcon)
            val name: TextView = itemView.findViewById(R.id.appName)
            val pkg: TextView = itemView.findViewById(R.id.appPackage)
            val checkbox: CheckBox = itemView.findViewById(R.id.appCheckbox)
        }
    }

    companion object {
        private val BANKING_KEYWORDS = listOf(
            "bank",
            "gcash",
            "maya",
            "paymaya",
            "bdo",
            "bpi",
            "metrobank",
            "unionbank",
            "gotyme",
            "seabank",
            "maribank",
            "landbank",
            "rcbc",
            "chinabank",
            "securitybank",
            "eastwest",
            "pnb",
            "cimb",
            "tonik",
            "komo",
            "coins.ph",
            "paypal",
            "wise",
            "revolut",
            "wallet",
            "finance",
        )
    }
}
