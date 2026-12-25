from django.contrib import admin

from .models import Report


@admin.register(Report)
class ReportAdmin(admin.ModelAdmin):
    list_display = ("id", "created_at", "user", "crack_id", "dish_id", "reviewed")
    list_filter = ("reviewed",)
    readonly_fields = ("user", "crack", "dish", "reason", "created_at", "content")
    list_select_related = ("user", "crack", "dish")

    @admin.display(description="Reported text")
    def content(self, obj):
        return (obj.crack or obj.dish).body

    def has_add_permission(self, request):
        return False

    def has_delete_permission(self, request, obj=None):
        return False
