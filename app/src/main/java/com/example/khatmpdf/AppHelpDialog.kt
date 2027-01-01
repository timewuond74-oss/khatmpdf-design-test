package com.example.khatmpdf

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object AppHelpDialog {

    fun show(context: Context) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.rgb(245, 247, 251))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        // ترويسة احترافية متناسقة مع هوية التطبيق
        val headerCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#071124"),
                    Color.parseColor("#0E2247")
                )
            ).apply {
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
        }

        headerCard.addView(TextView(context).apply {
            text = "حماية الصور والمستندات"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE047"))
            gravity = Gravity.CENTER
        })

        headerCard.addView(TextView(context).apply {
            text = "منظومة البصمة الجنائية الرقمية لتتبع وحماية الملفات"
            textSize = 12.5f
            setTextColor(Color.parseColor("#BAE6FD"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })

        root.addView(headerCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(10)
        })

        // شريط التبويبات للتنقل بين "حول التطبيق" و "دليل الاستخدام"
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val btnTabAbout = Button(context).apply {
            text = "حول التطبيق والمميزات"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            minHeight = dp(42)
        }

        val btnTabGuide = Button(context).apply {
            text = "دليل الاستخدام"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            minHeight = dp(42)
        }

        tabsRow.addView(btnTabAbout, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        })
        tabsRow.addView(btnTabGuide, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        root.addView(tabsRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(10)
        })

        // حاوية المحتوى القابلة للتمرير
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        val contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(contentContainer)

        val aboutLayout = buildAboutSection(context, ::dp)
        val guideLayout = buildGuideSection(context, ::dp)
        guideLayout.visibility = View.GONE

        contentContainer.addView(aboutLayout)
        contentContainer.addView(guideLayout)

        fun updateTabStyles(aboutSelected: Boolean) {
            if (aboutSelected) {
                btnTabAbout.setTextColor(Color.WHITE)
                btnTabAbout.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.rgb(47, 116, 245), Color.rgb(25, 83, 205))
                ).apply { cornerRadius = dp(12).toFloat() }

                btnTabGuide.setTextColor(Color.rgb(27, 42, 72))
                btnTabGuide.background = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.rgb(203, 213, 225))
                }
                aboutLayout.visibility = View.VISIBLE
                guideLayout.visibility = View.GONE
            } else {
                btnTabGuide.setTextColor(Color.WHITE)
                btnTabGuide.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.rgb(47, 116, 245), Color.rgb(25, 83, 205))
                ).apply { cornerRadius = dp(12).toFloat() }

                btnTabAbout.setTextColor(Color.rgb(27, 42, 72))
                btnTabAbout.background = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.rgb(203, 213, 225))
                }
                aboutLayout.visibility = View.GONE
                guideLayout.visibility = View.VISIBLE
            }
            scroll.scrollTo(0, 0)
        }

        updateTabStyles(true)
        btnTabAbout.setOnClickListener { updateTabStyles(true) }
        btnTabGuide.setOnClickListener { updateTabStyles(false) }

        val maxScrollHeight = (context.resources.displayMetrics.heightPixels * 0.50f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            maxScrollHeight
        ))

        AlertDialog.Builder(context)
            .setView(root)
            .setPositiveButton("إغلاق", null)
            .create()
            .showStyled()
    }

    private fun buildAboutSection(context: Context, dp: (Int) -> Int): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL

            addView(infoCard(
                context, dp,
                "ما هو التطبيق؟",
                "أداة أمنية متخصصة لحماية الملكية الفكرية وسرية الصور ومستندات PDF، عبر زرع بصمة جنائية رقمية غير مرئية تربط كل نسخة بهوية المستلم بدقة عالية."
            ))

            addView(infoCard(
                context, dp,
                "بصمة جنائية غير مرئية",
                "تُزرع البيانات التعريفية داخل بكسلات الصورة وصفحات المستند دون أي تشويه بصري أو علامات ظاهرة تؤثر على وضوح المحتوى."
            ))

            addView(infoCard(
                context, dp,
                "حصانة ضد القص ولقطات الشاشة",
                "النظام مزود بخوارزميات مزامنة ذكية تستطيع كشف هوية المستلم حتى بعد قص أجزاء من الصورة أو تصوير الشاشة."
            ))

            addView(infoCard(
                context, dp,
                "أمان البيانات والنسخ التلقائي",
                "يدعم التطبيق الدخول بالبصمة، ويحفظ سجل المستلمين في نسخ احتياطية مشفرة بكلمة مرور مع تحديث تلقائي عند الخروج من التطبيق."
            ))
        }
    }

    private fun buildGuideSection(context: Context, dp: (Int) -> Int): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL

            addView(infoCard(
                context, dp,
                "1. تأمين الدخول وإعداد البصمة",
                "سجّل الدخول بالبيانات الافتراضية (admin / 1234)، ثم اضغط على (تغيير اسم المستخدم وكلمة المرور) في شاشة الدخول لتعيين كلمة مرور خاصة وتفعيل الدخول بالبصمة."
            ))

            addView(infoCard(
                context, dp,
                "2. إضافة المستلمين وتفعيل النسخ الاحتياطي",
                "افتح (إدارة سجل المستلمين)، أضف اسم المستلم ورقم هاتفه ليحصل على معرف ثابت، ثم أنشئ نسخة احتياطية مشفرة مرة واحدة لتفعيل الحفظ التلقائي."
            ))

            addView(infoCard(
                context, dp,
                "3. حماية صورة أو مستند PDF",
                "اختر (حماية ملفات PDF) أو (حماية الصور)، حدد الملف المطلوب، اكتب اسم المستلم المسجل، ثم اضغط (إنشاء ومشاركة) لإرسال النسخة المحمية."
            ))

            addView(infoCard(
                context, dp,
                "4. فحص الملفات وكشف مصدر التسريب",
                "عند رصد ملف مسرّب، استخدم (فحص ملف محمي) لتحليله فوراً، أو استخدم (استخراج العلامة بالمقارنة) في حال كانت الصورة لقطة شاشة مقصوصة."
            ))
        }
    }

    private fun infoCard(context: Context, dp: (Int) -> Int, title: String, body: String): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(220, 228, 239))
            }
            elevation = dp(1).toFloat()

            addView(TextView(context).apply {
                text = title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(29, 78, 216))
                setPadding(0, 0, 0, dp(4))
            })

            addView(TextView(context).apply {
                text = body
                textSize = 13f
                setTextColor(Color.rgb(51, 65, 85))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }.also { card ->
            card.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
    }
}
