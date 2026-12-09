package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.ApprovalOutcome
import dev.omalauncher.system.devicecontrol.PendingApproval
import dev.omalauncher.system.devicecontrol.PendingQuestion
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
class ConfirmCardView(
    context: Context,
    private val onApproval: (ApprovalOutcome) -> Unit,
    private val onAnswer: (String) -> Unit,
    private val onStop: () -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density

    private val cardContainer: LinearLayout
    private val cardBackground: GradientDrawable
    private val badgeView: TextView
    private val titleView: TextView
    private val summaryScroll: ScrollView
    private val summaryView: TextView
    private val replyInput: EditText
    private val approvalButtonsRow: LinearLayout
    private val allowButton: TextView
    private val handOffButton: TextView
    private val denyButton: TextView
    private val questionButtonsRow: LinearLayout
    private val sendButton: TextView
    private val stopButton: TextView

    private var activeQuestionWaitId: String? = null

    init {
        val outerH = (12f * density).roundToInt()
        val outerBottom = (20f * density).roundToInt()
        setPadding(outerH, (8f * density).roundToInt(), outerH, outerBottom)

        cardBackground =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * density
                setColor(Color.argb(245, 15, 17, 24))
                setStroke((1.5f * density).roundToInt().coerceAtLeast(1), Color.argb(150, 245, 158, 11))
            }

        cardContainer =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val pad = (16f * density).roundToInt()
                setPadding(pad, pad, pad, pad)
                elevation = 14f * density
                background = cardBackground
            }

        badgeView =
            TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding((9f * density).roundToInt(), (3f * density).roundToInt(), (9f * density).roundToInt(), (3f * density).roundToInt())
            }
        cardContainer.addView(
            badgeView,
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8f * density).roundToInt()
            },
        )

        titleView =
            TextView(context).apply {
                setTextColor(Color.rgb(243, 244, 248))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(Typeface.DEFAULT_BOLD)
            }
        cardContainer.addView(
            titleView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6f * density).roundToInt()
            },
        )

        summaryView =
            TextView(context).apply {
                setTextColor(Color.rgb(184, 192, 212))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
        summaryScroll =
            MaxHeightScrollView(context, (140f * density).roundToInt()).apply {
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = false
                addView(summaryView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        cardContainer.addView(
            summaryScroll,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (12f * density).roundToInt()
            },
        )

        replyInput =
            EditText(context).apply {
                hint = context.getString(R.string.device_control_reply_hint)
                setHintTextColor(Color.rgb(122, 130, 152))
                setTextColor(Color.rgb(243, 244, 248))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                imeOptions = EditorInfo.IME_ACTION_SEND
                maxLines = 3
                val pH = (12f * density).roundToInt()
                val pV = (10f * density).roundToInt()
                setPadding(pH, pV, pH, pV)
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f * density
                        setColor(Color.argb(255, 24, 28, 40))
                        setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(64, 255, 255, 255))
                    }
                visibility = GONE
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEND) {
                        submitReply()
                        true
                    } else {
                        false
                    }
                }
            }
        cardContainer.addView(
            replyInput,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (12f * density).roundToInt()
            },
        )

        approvalButtonsRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
        allowButton =
            buildActionButton(
                label = "✓ ${context.getString(R.string.device_control_allow)}",
                fillColor = Color.rgb(34, 197, 94),
                strokeColor = Color.TRANSPARENT,
                textColor = Color.rgb(5, 46, 22),
            ) { onApproval(ApprovalOutcome.Allow) }
        handOffButton =
            buildActionButton(
                label = "↗ ${context.getString(R.string.device_control_on_screen)}",
                fillColor = Color.argb(46, 77, 142, 255),
                strokeColor = Color.argb(120, 77, 142, 255),
                textColor = Color.rgb(191, 219, 254),
            ) { onApproval(ApprovalOutcome.HandOffToMain) }
        denyButton =
            buildActionButton(
                label = "✕ ${context.getString(R.string.device_control_deny)}",
                fillColor = Color.argb(50, 239, 68, 68),
                strokeColor = Color.argb(105, 239, 68, 68),
                textColor = Color.rgb(252, 165, 165),
            ) { onApproval(ApprovalOutcome.Deny) }
        approvalButtonsRow.addView(allowButton, weightedButtonParams(endGapDp = 8f))
        approvalButtonsRow.addView(handOffButton, weightedButtonParams(endGapDp = 8f))
        approvalButtonsRow.addView(denyButton, weightedButtonParams(endGapDp = 0f))
        cardContainer.addView(approvalButtonsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        questionButtonsRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                visibility = GONE
            }
        sendButton =
            buildActionButton(
                label = context.getString(R.string.device_control_send),
                fillColor = Color.rgb(77, 142, 255),
                strokeColor = Color.TRANSPARENT,
                textColor = Color.rgb(8, 12, 24),
            ) { submitReply() }
        stopButton =
            buildActionButton(
                label = "✕ ${context.getString(R.string.device_control_stop)}",
                fillColor = Color.argb(50, 239, 68, 68),
                strokeColor = Color.argb(105, 239, 68, 68),
                textColor = Color.rgb(252, 165, 165),
            ) { onStop() }
        questionButtonsRow.addView(sendButton, weightedButtonParams(endGapDp = 8f))
        questionButtonsRow.addView(stopButton, weightedButtonParams(endGapDp = 0f))
        cardContainer.addView(questionButtonsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(cardContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun render(
        approval: PendingApproval?,
        question: PendingQuestion?,
        showHandOff: Boolean = approval?.isVirtual == true,
    ) {
        when {
            approval != null -> {
                activeQuestionWaitId = null
                cardBackground.setStroke((1.5f * density).roundToInt().coerceAtLeast(1), Color.argb(165, 245, 158, 11))
                styleBadge(Color.rgb(251, 191, 36), Color.argb(42, 245, 158, 11))
                badgeView.text = context.getString(R.string.device_control_confirm_badge)
                titleView.visibility = VISIBLE
                titleView.text = context.getString(R.string.device_control_confirm_title)
                summaryView.text =
                    if (approval.appPackage.isNotBlank()) {
                        context.getString(R.string.device_control_confirm_action_in_app, approval.label, approval.appPackage)
                    } else {
                        context.getString(R.string.device_control_confirm_action, approval.label)
                    }
                replyInput.visibility = GONE
                approvalButtonsRow.visibility = VISIBLE
                handOffButton.visibility = if (showHandOff) VISIBLE else GONE
                questionButtonsRow.visibility = GONE
            }
            question != null -> {
                cardBackground.setStroke((1.5f * density).roundToInt().coerceAtLeast(1), Color.argb(160, 77, 142, 255))
                styleBadge(Color.rgb(138, 180, 255), Color.argb(44, 77, 142, 255))
                badgeView.text = context.getString(R.string.device_control_question_badge)
                titleView.visibility = GONE
                summaryView.text = question.question
                val isNewQuestion = activeQuestionWaitId != question.waitId
                if (isNewQuestion) {
                    activeQuestionWaitId = question.waitId
                    replyInput.setText("")
                }
                replyInput.visibility = VISIBLE
                approvalButtonsRow.visibility = GONE
                questionButtonsRow.visibility = VISIBLE
                if (isNewQuestion) {
                    requestReplyFocusAndIme()
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && activeQuestionWaitId != null && replyInput.visibility == VISIBLE && !replyInput.hasFocus()) {
            requestReplyFocusAndIme()
        }
    }

    private fun requestReplyFocusAndIme() {
        replyInput.post {
            if (replyInput.visibility != VISIBLE || !isAttachedToWindow) return@post
            replyInput.requestFocus()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                replyInput.windowInsetsController?.show(WindowInsets.Type.ime())
            } else {
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(replyInput, 0)
            }
        }
    }

    private fun submitReply() {
        val text = replyInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        onAnswer(text)
    }

    private fun styleBadge(
        textColor: Int,
        fillColor: Int,
    ) {
        badgeView.setTextColor(textColor)
        badgeView.background =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 99f * density
                setColor(fillColor)
            }
    }

    private fun buildActionButton(
        label: String,
        fillColor: Int,
        strokeColor: Int,
        textColor: Int,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            val pV = (11f * density).roundToInt()
            val pH = (10f * density).roundToInt()
            setPadding(pH, pV, pH, pV)
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * density
                    setColor(fillColor)
                    if (strokeColor != Color.TRANSPARENT) {
                        setStroke((1f * density).roundToInt().coerceAtLeast(1), strokeColor)
                    }
                }
            setOnClickListener { onClick() }
        }

    private fun weightedButtonParams(endGapDp: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = (endGapDp * density).roundToInt()
        }

    private class MaxHeightScrollView(
        context: Context,
        private val maxHeightPx: Int,
    ) : ScrollView(context) {
        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val capped = View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }
}
