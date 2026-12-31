package com.milo.app

import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.milo.app.databinding.ActivitySettingsBinding

/**
 * Where you paste your own free AI keys so Milo can actually answer
 * questions. Keys never ship in the source code (this repo is public),
 * so each person adds their own here — stored only on this phone.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private var keysVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        title = "Add AI keys"

        binding.inputGroqKey.setText(ApiKeys.getGroqKey(this))
        binding.inputOpenRouterKey.setText(ApiKeys.getOpenRouterKey(this))
        binding.inputGeminiKey.setText(ApiKeys.getGeminiKey(this))

        binding.btnSaveKeys.setOnClickListener {
            ApiKeys.save(
                this,
                binding.inputGroqKey.text.toString(),
                binding.inputOpenRouterKey.text.toString(),
                binding.inputGeminiKey.text.toString()
            )
            Toast.makeText(this, "Saved. Milo will use these next time you ask it something.", Toast.LENGTH_LONG).show()
            finish()
        }

        binding.btnShowKeys.setOnClickListener {
            keysVisible = !keysVisible
            val type = if (keysVisible)
                InputType.TYPE_CLASS_TEXT
            else
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

            listOf(binding.inputGroqKey, binding.inputOpenRouterKey, binding.inputGeminiKey).forEach {
                it.inputType = type
                it.setSelection(it.text.length)
            }
            binding.btnShowKeys.text = if (keysVisible) "🙈 Hide what I typed" else "👁 Show what I typed"
        }
    }
}
