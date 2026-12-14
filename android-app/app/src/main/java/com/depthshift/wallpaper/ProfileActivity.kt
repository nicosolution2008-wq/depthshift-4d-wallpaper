package com.depthshift.wallpaper

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import java.util.Calendar
import java.util.Locale

class ProfileActivity : AppCompatActivity() {

    private lateinit var profilePrefs: ProfilePrefs
    private lateinit var wallpaperPrefs: WallpaperPrefs
    private lateinit var ivProfileAvatar: ImageView
    private lateinit var etProfileName: EditText
    private lateinit var etProfileDob: EditText
    private lateinit var chipGroupGender: ChipGroup
    private var selectedGender = "Male"

    private val pickAvatarLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val ok = profilePrefs.saveAvatarFromUri(uri)
                if (ok) {
                    refreshAvatarPreview()
                    Toast.makeText(this, R.string.toast_avatar_saved, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, R.string.toast_avatar_error, Toast.LENGTH_SHORT).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)

        profilePrefs = ProfilePrefs(this)
        wallpaperPrefs = WallpaperPrefs(this)

        val btnBack: MaterialButton = findViewById(R.id.btnProfileBack)
        val btnPickAvatar: MaterialButton = findViewById(R.id.btnPickAvatar)
        val btnSaveProfile: MaterialButton = findViewById(R.id.btnSaveProfile)
        val btnSwitchAccount: MaterialButton = findViewById(R.id.btnSwitchAccount)
        ivProfileAvatar = findViewById(R.id.ivProfileAvatar)
        etProfileName = findViewById(R.id.etProfileName)
        etProfileDob = findViewById(R.id.etProfileDob)
        chipGroupGender = findViewById(R.id.chipGroupGender)

        val isOnboarding = intent.getBooleanExtra(EXTRA_ONBOARDING, false)
        btnBack.visibility = if (isOnboarding && !profilePrefs.isProfileCompleted()) View.GONE else View.VISIBLE
        btnSwitchAccount.visibility = if (profilePrefs.isProfileCompleted()) View.VISIBLE else View.GONE

        btnBack.setOnClickListener { finish() }

        etProfileName.setText(profilePrefs.getUserName())
        etProfileDob.setText(profilePrefs.getUserDob())

        etProfileDob.setOnClickListener { showDobPicker() }

        val currentGender = profilePrefs.getUserGender()
        when (currentGender) {
            "Female" -> {
                selectedGender = "Female"
                chipGroupGender.check(R.id.chipGenderFemale)
            }
            "Other" -> {
                selectedGender = "Other"
                chipGroupGender.check(R.id.chipGenderOther)
            }
            else -> {
                selectedGender = "Male"
                chipGroupGender.check(R.id.chipGenderMale)
            }
        }

        chipGroupGender.setOnCheckedStateChangeListener { _, checkedIds ->
            selectedGender = when (checkedIds.firstOrNull()) {
                R.id.chipGenderFemale -> "Female"
                R.id.chipGenderOther -> "Other"
                else -> "Male"
            }
        }

        btnPickAvatar.setOnClickListener {
            try {
                pickAvatarLauncher.launch(arrayOf("image/*"))
            } catch (_: Exception) {
            }
        }

        btnSwitchAccount.setOnClickListener {
            profilePrefs.logoutToSwitchAccount()
            etProfileName.setText("")
            etProfileDob.setText("")
            ivProfileAvatar.setImageResource(R.drawable.ic_person_avatar)
            btnSwitchAccount.visibility = View.GONE
            btnBack.visibility = View.GONE
            Toast.makeText(this, R.string.toast_enter_account_login, Toast.LENGTH_SHORT).show()
        }

        btnSaveProfile.setOnClickListener {
            val name = etProfileName.text.toString().trim()
            val dob = etProfileDob.text.toString().trim()
            if (name.length < 2) {
                Toast.makeText(this, R.string.toast_name_required, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (dob.isBlank()) {
                Toast.makeText(this, R.string.toast_dob_required, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val result = profilePrefs.loginOrCreateAccount(name, selectedGender, dob, wallpaperPrefs)
            val msg = if (result.restored) {
                getString(R.string.toast_account_restored, result.name)
            } else {
                getString(R.string.toast_profile_saved, result.name)
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            finish()
        }

        refreshAvatarPreview()
    }

    private fun showDobPicker() {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR) - 18
        val month = cal.get(Calendar.MONTH)
        val day = cal.get(Calendar.DAY_OF_MONTH)
        DatePickerDialog(this, { _, y, m, d ->
            val formatted = String.format(Locale.US, "%02d/%02d/%04d", d, m + 1, y)
            etProfileDob.setText(formatted)
        }, year, month, day).show()
    }

    private fun refreshAvatarPreview() {
        val file = profilePrefs.getAvatarFile()
        if (file.exists() && file.length() > 500L) {
            try {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    ivProfileAvatar.setImageBitmap(bmp)
                    return
                }
            } catch (_: Exception) {
            }
        }
        ivProfileAvatar.setImageResource(R.drawable.ic_person_avatar)
    }

    companion object {
        const val EXTRA_ONBOARDING = "extra_onboarding"
    }
}
