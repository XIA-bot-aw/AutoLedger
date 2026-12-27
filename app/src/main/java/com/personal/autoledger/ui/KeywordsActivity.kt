package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule

/** 关键词库管理：内置关键词分类库（优先级低于用户自定义规则），支持按分类筛选、添加、删除 */
class KeywordsActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main
    private val allItems = ArrayList<CategoryRule>()
    private val visibleItems = ArrayList<CategoryRule>()
    private var categoryFilter: String? = null
    private lateinit var adapter: BaseAdapter

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_keywords)
        Ui.applyInsets(findViewById(R.id.keywords_root))
        findViewById<View>(R.id.keywords_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_add_keyword).setOnClickListener {
            val fixed = categoryFilter
            RuleDialogs.showAddRule(this, "添加关键词", fixed) { keyword, category ->
                io.execute {
                    val ok = dao.addRule(keyword, category, CategoryRule.PRIORITY_BUILTIN)
                    main.post {
                        toast(if (ok) "已添加关键词：$keyword → $category" else "添加失败")
                        if (ok) load()
                    }
                }
            }
        }

        adapter = object : BaseAdapter() {
            override fun getCount(): Int = visibleItems.size
            override fun getItem(position: Int): CategoryRule = visibleItems[position]
            override fun getItemId(position: Int): Long = visibleItems[position].id
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: layoutInflater.inflate(R.layout.item_keyword, parent, false)
                val rule = visibleItems[position]
                view.findViewById<TextView>(R.id.kw_text).text = rule.keyword
                view.findViewById<TextView>(R.id.kw_category).text = rule.category
                return view
            }
        }
        val listView = findViewById<ListView>(R.id.list_keywords)
        listView.adapter = adapter
        listView.emptyView = findViewById(R.id.empty_keywords)
        listView.setOnItemClickListener { _, _, position, _ ->
            val rule = visibleItems[position]
            AlertDialog.Builder(this)
                .setTitle("删除关键词")
                .setMessage("从关键词库删除「${rule.keyword} → ${rule.category}」？")
                .setPositiveButton("删除") { _, _ ->
                    io.execute {
                        dao.deleteRule(rule.id)
                        main.post { load() }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }

        val spinner = findViewById<Spinner>(R.id.keyword_filter_category)
        val options = listOf("全部分类") + Categories.ALL
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, options
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                categoryFilter = if (position <= 0) null else options[position]
                applyFilter()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        io.execute {
            val rules = dao.getRules(CategoryRule.PRIORITY_BUILTIN)
            main.post {
                if (isFinishing) return@post
                allItems.clear()
                allItems.addAll(rules)
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val filter = categoryFilter
        visibleItems.clear()
        if (filter == null) visibleItems.addAll(allItems) else visibleItems.addAll(allItems.filter { it.category == filter })
        adapter.notifyDataSetChanged()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
