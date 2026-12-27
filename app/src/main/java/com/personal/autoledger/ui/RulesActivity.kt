package com.personal.autoledger.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.model.CategoryRule

/** 分类规则管理：用户自定义的「商户 → 分类」规则（优先级最高） */
class RulesActivity : Activity() {

    private val dao get() = App.instance.dao
    private val io get() = App.instance.io
    private val main get() = App.instance.main
    private val items = ArrayList<CategoryRule>()
    private lateinit var adapter: BaseAdapter

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_rules)
        Ui.applyInsets(findViewById(R.id.rules_root))
        findViewById<View>(R.id.rules_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_add_rule).setOnClickListener {
            RuleDialogs.showAddRule(this, "添加分类规则", null) { keyword, category ->
                io.execute {
                    val ok = dao.addRule(keyword, category, CategoryRule.PRIORITY_USER)
                    main.post {
                        toast(if (ok) "已添加规则：$keyword → $category" else "添加失败")
                        if (ok) load()
                    }
                }
            }
        }
        adapter = object : BaseAdapter() {
            override fun getCount(): Int = items.size
            override fun getItem(position: Int): CategoryRule = items[position]
            override fun getItemId(position: Int): Long = items[position].id
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: layoutInflater.inflate(R.layout.item_rule, parent, false)
                val rule = items[position]
                view.findViewById<TextView>(R.id.rule_keyword).text = rule.keyword
                view.findViewById<TextView>(R.id.rule_category).text = rule.category
                return view
            }
        }
        val listView = findViewById<ListView>(R.id.list_rules)
        listView.adapter = adapter
        listView.emptyView = findViewById(R.id.empty_rules)
        listView.setOnItemClickListener { _, _, position, _ ->
            val rule = items[position]
            AlertDialog.Builder(this)
                .setTitle("删除规则")
                .setMessage("删除规则「${rule.keyword} → ${rule.category}」？")
                .setPositiveButton("删除") { _, _ ->
                    io.execute {
                        dao.deleteRule(rule.id)
                        main.post { load() }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        io.execute {
            val rules = dao.getRules(CategoryRule.PRIORITY_USER)
            main.post {
                if (isFinishing) return@post
                items.clear()
                items.addAll(rules)
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
