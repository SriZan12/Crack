from django.contrib import admin
from django.contrib.auth.admin import UserAdmin

from .models import User


@admin.register(User)
class MemberAdmin(UserAdmin):
    readonly_fields = ("username", "avatar")
    fieldsets = (*UserAdmin.fieldsets, ("Crack", {"fields": ("avatar",)}))

    def has_add_permission(self, request):
        return False

    def has_delete_permission(self, request, obj=None):
        return False
